package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchSettings;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy;
import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingException;
import com.serliunx.langchain.knowledge.index.KnowledgeHybridRetriever;
import com.serliunx.langchain.knowledge.index.KnowledgeHybridRetriever.SearchScope;
import com.serliunx.langchain.knowledge.index.KnowledgeSearchResultCache;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper.PublishedProfile;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchActivityRecorder;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.CacheUse;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 校验知识库归属和索引模型兼容性，执行标题、正文关键词和向量的混合检索。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Service
@EnableConfigurationProperties(KnowledgeSearchStrategy.class)
public class KnowledgeSearchServiceImpl implements KnowledgeSearchService {

    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeSearchMapper searchMapper;
    private final KnowledgeHybridRetriever retriever;
    private final KnowledgeSearchResultCache cache;
    private final KnowledgeSearchMetricsRecorder metrics;
    private final ObjectMapper json;
    private final KnowledgeSearchActivityRecorder activity;
    private final KnowledgeSearchStrategy defaults;
    private final ResourceUsageService resources;
    private final WorkloadService workload;

    /**
     * 创建知识库检索服务。
     *
     * @param knowledgeBaseService 用于确认当前账号拥有指定知识库的服务
     * @param searchMapper 用于查询向量扩展和切片相似度
     * @param retriever 负责标题、正文关键词和向量召回的检索组件
     * @param cache 用于复用相同请求及数据库版本下的检索结果
     * @param metrics 用于记录已授权请求的检索结果和耗时
     * @param json 检索设置序列化器
     * @param global 全局检索选项
     * @param activity 检索热度和未命中问题统计
     * @param resources 每日检索用量台账
     * @param workload 检索并发控制
     */
    public KnowledgeSearchServiceImpl(KnowledgeBaseService knowledgeBaseService,
                                      KnowledgeSearchMapper searchMapper,
                                      KnowledgeHybridRetriever retriever, KnowledgeSearchResultCache cache,
                                      KnowledgeSearchMetricsRecorder metrics, ObjectMapper json,
                                      KnowledgeSearchStrategy global, KnowledgeSearchActivityRecorder activity,
                                      ResourceUsageService resources, WorkloadService workload) {
        this.resources = resources;
        this.workload = workload;
        this.knowledgeBaseService = knowledgeBaseService;
        this.searchMapper = searchMapper;
        this.retriever = retriever;
        this.cache = cache;
        this.metrics = metrics;
        this.json = json;
        this.activity = activity;
        this.defaults = KnowledgeSearchStrategy.DEFAULT.resolve(global, null);
    }

    /**
     * 核对当前账号的知识库权限，使用兼容索引进行混合检索。
     *
     * @param ownerAccountId 当前账号标识
     * @param knowledgeBaseIds 待检索的知识库标识列表
     * @param question 待向量化的问题
     * @param topK 最多返回的切片数，为 {@code null} 时使用默认值
     * @param source 平台或开放接口请求来源
     * @return 相关切片及来源文档，没有已发布索引时返回空列表
     * @throws ApiException 参数无效、知识库不可访问、索引模型不匹配或向量服务不可用时抛出
     */
    @Override
    public KnowledgeSearchResponse search(UUID ownerAccountId, List<UUID> knowledgeBaseIds, String question, Integer topK,
                                          Source source) {
        return search(ownerAccountId, new KnowledgeSearchRequest(null, knowledgeBaseIds, question, topK), source);
    }

    /**
     * 读取指定账号的单库策略及默认筛选。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeSearchSettings settings(UUID owner, UUID id) {
        return resolve(owner, List.of(id), null).get(id);
    }

    /**
     * 按账号写入配置，并回读合并全局默认值后的结果。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional
    public KnowledgeSearchSettings saveSettings(UUID owner, KnowledgeSearchSettings settings) {
        if (settings.knowledgeBaseId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "知识库标识不能为空");
        }
        defaults.resolve(settings.strategy(), null);
        KnowledgeSearchFilters.EMPTY.resolve(settings.filters());
        if (searchMapper.saveSettings(owner, settings.knowledgeBaseId(), json.writeValueAsString(settings)) != 1) {
            throw notFound();
        }
        return settings(owner, settings.knowledgeBaseId());
    }

    private Map<UUID, KnowledgeSearchSettings> resolve(UUID owner, List<UUID> ids, KnowledgeSearchRequest request) {
        return resolve(owner, ids, request, null);
    }

    private Map<UUID, KnowledgeSearchSettings> resolve(UUID owner, List<UUID> ids, KnowledgeSearchRequest request,
                                                        KnowledgeSearchStrategy application) {
        var settings = new LinkedHashMap<UUID, KnowledgeSearchSettings>();
        for (var row : searchMapper.settings(owner, ids)) {
            var saved = json.readValue(row.json(), KnowledgeSearchSettings.class);
            var strategy = defaults.resolve(saved.strategy(), null);
            var filters = KnowledgeSearchFilters.EMPTY.resolve(saved.filters());
            if (request != null) {
                if (application != null) strategy = strategy.resolve(application, null);
                strategy = strategy.resolve(request.strategy(), request.topK());
                filters = filters.resolve(request.filters());
            }
            settings.put(row.id(), new KnowledgeSearchSettings(row.id(), strategy, filters));
        }
        if (settings.size() != ids.size()) throw notFound();
        return settings;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
    }

    /**
     * 按请求解析权限、有效策略与缓存，另行附上本次耗时和追踪标识。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeSearchResponse search(UUID ownerAccountId, KnowledgeSearchRequest request, Source source) {
        return execute(ownerAccountId, request, source, false, ownerAccountId, null);
    }

    /** 仅接受由协作服务生成的文档白名单，先缩小召回范围再读取缓存。 */
    @Override
    public List<KnowledgeSearchMatch> searchAccessible(UUID owner, UUID actor, UUID library, List<UUID> documents,
                                                       String question, int topK) {
        var request = new KnowledgeSearchRequest(null, List.of(library), question, topK);
        return execute(owner, request, Source.PLATFORM, false, Objects.requireNonNull(actor),
                List.copyOf(documents)).records();
    }

    /**
     * 实测每次召回耗时，避免评测批次影响工作台。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeSearchResponse evaluate(UUID owner, KnowledgeSearchRequest request) {
        return execute(owner, request, Source.PLATFORM, true, owner, null);
    }

    private KnowledgeSearchResponse execute(UUID ownerAccountId, KnowledgeSearchRequest request, Source source,
                                              boolean evaluation, UUID caller, List<UUID> allowed) {
        var scopes = allowed == null ? Map.<UUID,List<UUID>>of() : Map.of(request.requireKnowledgeBaseIds().getFirst(), allowed);
        return executeScoped(ownerAccountId, request, source, evaluation, caller, null, scopes);
    }

    /** 应用默认策略按字段继承，白名单与客户端条件同时满足后再召回。 */
    @Override
    public KnowledgeSearchResponse searchApplication(UUID owner, KnowledgeSearchRequest request,
                                                       KnowledgeSearchStrategy strategy, Map<UUID,List<UUID>> scopes) {
        return executeScoped(owner, request, Source.OPEN_API, false, owner, strategy, scopes);
    }

    private KnowledgeSearchResponse executeScoped(UUID ownerAccountId, KnowledgeSearchRequest request, Source source,
            boolean evaluation, UUID caller, KnowledgeSearchStrategy application, Map<UUID,List<UUID>> allowed) {
        long started = System.nanoTime();
        String normalizedQuestion = normalizeQuestion(request.question());
        var all = knowledgeBaseService.findAll(ownerAccountId, request.requireKnowledgeBaseIds());
        var settings = resolve(ownerAccountId, all.stream().map(KnowledgeBaseResponse::id).toList(), request, application);
        for (var entry : allowed.entrySet()) {
            var library = entry.getKey();
            var setting = settings.get(library);
            if (setting == null) continue;
            var original = setting.filters();
            var include = original.documentIds();
            var visible = entry.getValue().stream().filter(id -> include.isEmpty() || include.contains(id))
                    .distinct().sorted().toList();
            if (visible.isEmpty()) {
                settings.remove(library);
                continue;
            }
            var scoped = new KnowledgeSearchFilters(visible, original.tags(), original.formats(), original.from(),
                    original.to(), original.metadata());
            settings.put(library, new KnowledgeSearchSettings(library, setting.strategy(), scoped));
        }
        if (settings.isEmpty()) {
            workload.checkCachedSearch(caller);
            resources.search(caller);
            return new KnowledgeSearchResponse(List.of(), UUID.randomUUID(), 0, CacheUse.SKIPPED, List.of(), List.of());
        }
        var libraries = all.stream().filter(base -> settings.containsKey(base.id())).toList();
        var libraryIds = libraries.stream().map(KnowledgeBaseResponse::id).toList();
        int limit = settings.values().stream().mapToInt(setting -> setting.strategy().topK()).max().orElseThrow();
        var attempt = new SearchAttempt();
        var revisions = searchMapper.findCacheRevisions(ownerAccountId, libraryIds);
        if (revisions.size() != libraryIds.size()) throw notFound();
        Runnable verifyRevisions = () -> {
            if (!revisions.equals(searchMapper.findCacheRevisions(ownerAccountId, libraryIds))) {
                throw new ApiException(HttpStatus.CONFLICT, CommonApiCode.CONFLICT, "检索期间知识库内容或有效范围发生变化，请重试");
            }
        };
        Supplier<KnowledgeSearchResponse> load = () -> workload.search(caller, () -> {
            resources.search(caller);
            attempt.recalled = true;
            attempt.fresh = retrieve(ownerAccountId, libraries, normalizedQuestion, limit, settings);
            // 召回、模型重排和读上下文可能跨越审核发布、归档或到期边界，写缓存前复核。
            verifyRevisions.run();
            return attempt.fresh;
        });
        try {
            KnowledgeSearchResponse result;
            if (!evaluation && cache.enabled()) {
                result = cache.getOrLoad(caller, libraries, revisions, normalizedQuestion, List.copyOf(settings.values()),
                        use -> attempt.cacheUse = use, load);
            } else {
                result = load.get();
            }
            // 缓存命中也计入日额度，被并发限制直接拒绝的请求不消耗次数。
            if (attempt.cacheUse == CacheUse.HIT) {
                workload.checkCachedSearch(caller);
                resources.search(caller);
            }
            // 命中 Redis 或并发请求抢先填充时，返回的不是本次已复核的实例。
            if (result != attempt.fresh) verifyRevisions.run();
            attempt.matched = !result.records().isEmpty();
            attempt.succeeded = true;
            if (!evaluation) {
                activity.record(ownerAccountId, libraryIds, normalizedQuestion, attempt.matched);
            }
            return new KnowledgeSearchResponse(result.records(), UUID.randomUUID(), (System.nanoTime() - started) / 1_000_000,
                    attempt.cacheUse, result.libraries(), result.diagnostics(), result.trace());
        } finally {
            if (!evaluation) {
                UUID libraryId = libraryIds.size() == 1 ? libraryIds.getFirst() : null;
                metrics.record(ownerAccountId, libraryId, source, attempt.cacheUse, attempt.succeeded, attempt.matched,
                        attempt.recalled, started);
            }
        }
    }

    private KnowledgeSearchResponse retrieve(UUID ownerAccountId,
                                             List<KnowledgeBaseResponse> libraries, String normalizedQuestion, int limit,
                                             Map<UUID, KnowledgeSearchSettings> settings) {
        var publishedByLibrary = searchMapper.publishedProfiles(ownerAccountId, List.copyOf(settings.values())).stream()
                .collect(Collectors.groupingBy(PublishedProfile::library));
        var scopes = new LinkedHashMap<SearchScope, List<UUID>>();
        for (var library : libraries) {
            var publishedInLibrary = publishedByLibrary.get(library.id());
            if (publishedInLibrary == null) {
                continue;
            }
            var profile = library.indexSettings().embeddingProfile();
            var inputVersions = publishedInLibrary.stream()
                    .filter(published -> profile.provider().equals(published.provider())
                            && profile.model().equals(published.model())
                            && Objects.equals(profile.dimensions(), published.dimensions()))
                    .map(PublishedProfile::inputVersion)
                    .distinct().sorted().toList();
            if (inputVersions.isEmpty()) {
                throw new ApiException(HttpStatus.CONFLICT, CommonApiCode.CONFLICT,
                        "知识库的索引模型与当前配置不匹配，请重建索引后检索");
            }
            var setting = settings.get(library.id());
            for (int version : inputVersions) {
                scopes.computeIfAbsent(new SearchScope(profile, version, setting.strategy(), setting.filters()),
                        key -> new ArrayList<>()).add(library.id());
            }
        }

        String vectorSchema = scopes.isEmpty() ? "" : searchMapper.findVectorExtensionSchema();
        if (vectorSchema == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                    "PostgreSQL 向量扩展暂不可用");
        }

        try {
            var diagnostics = new ArrayList<KnowledgeSearchResponse.Diagnostic>();
            var trace = new ArrayList<KnowledgeSearchResponse.Trace>();
            var hits = retriever.retrieve(ownerAccountId, scopes, normalizedQuestion, limit, vectorSchema, diagnostics, trace);
            var reports = libraries.stream().map(library -> {
                int count = (int) hits.stream().filter(hit -> hit.knowledgeBaseId().equals(library.id())).count();
                String status = !publishedByLibrary.containsKey(library.id()) ? "EMPTY" : count == 0 ? "NO_MATCH" : "HIT";
                return new KnowledgeSearchResponse.Library(library.id(), library.name(), status, count,
                        settings.get(library.id()).strategy());
            }).toList();
            return new KnowledgeSearchResponse(hits, null, 0, null, reports, diagnostics, trace);
        } catch (KnowledgeEmbeddingException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                    "向量模型服务暂不可用", exception);
        }
    }

    private static String normalizeQuestion(String question) {
        String normalized = question == null ? "" : question.strip();
        if (normalized.codePoints().allMatch(value -> Character.isWhitespace(value) || Character.isSpaceChar(value))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "检索问题不能为空");
        }
        if (normalized.codePointCount(0, normalized.length()) > MAX_QUESTION_LENGTH || normalized.indexOf('\0') >= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST,
                    "检索问题最多包含 " + MAX_QUESTION_LENGTH + " 个字符，且不能包含空字符");
        }
        com.serliunx.langchain.knowledge.index.ExactSearchExpression.parse(normalized);
        return normalized;
    }

    private static final class SearchAttempt {
        private KnowledgeSearchResponse fresh;
        private CacheUse cacheUse = CacheUse.SKIPPED;
        private boolean succeeded;
        private boolean matched;
        private boolean recalled;
    }
}
