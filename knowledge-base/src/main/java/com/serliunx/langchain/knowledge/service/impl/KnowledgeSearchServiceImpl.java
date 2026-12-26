package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingException;
import com.serliunx.langchain.knowledge.index.KnowledgeHybridRetriever;
import com.serliunx.langchain.knowledge.index.KnowledgeHybridRetriever.SearchScope;
import com.serliunx.langchain.knowledge.index.KnowledgeSearchResultCache;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.CacheUse;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
public class KnowledgeSearchServiceImpl implements KnowledgeSearchService {

    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeSearchMapper searchMapper;
    private final KnowledgeHybridRetriever retriever;
    private final KnowledgeSearchResultCache cache;
    private final KnowledgeSearchMetricsRecorder metrics;

    /**
     * 创建知识库检索服务。
     *
     * @param knowledgeBaseService 用于确认当前账号拥有指定知识库的服务
     * @param documentMapper 用于查询已发布文档的索引模型
     * @param searchMapper 用于查询向量扩展和切片相似度
     * @param retriever 负责标题、正文关键词和向量召回的检索组件
     * @param cache 用于复用相同请求及数据库版本下的检索结果
     * @param metrics 用于记录已授权请求的检索结果和耗时
     */
    public KnowledgeSearchServiceImpl(KnowledgeBaseService knowledgeBaseService,
                                      KnowledgeDocumentMapper documentMapper, KnowledgeSearchMapper searchMapper,
                                      KnowledgeHybridRetriever retriever, KnowledgeSearchResultCache cache,
                                      KnowledgeSearchMetricsRecorder metrics) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentMapper = documentMapper;
        this.searchMapper = searchMapper;
        this.retriever = retriever;
        this.cache = cache;
        this.metrics = metrics;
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
        long started = System.nanoTime();
        String normalizedQuestion = normalizeQuestion(question);
        int limit = topK == null ? DEFAULT_TOP_K : topK;
        if (limit < 1 || limit > MAX_TOP_K) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST,
                    "检索条数须在 1 至 " + MAX_TOP_K + " 之间");
        }
        var libraries = knowledgeBaseService.findAll(ownerAccountId, knowledgeBaseIds);
        var libraryIds = libraries.stream().map(KnowledgeBaseResponse::id).toList();
        var attempt = new SearchAttempt();
        Supplier<KnowledgeSearchResponse> load = () -> {
            attempt.recalled = true;
            return retrieve(ownerAccountId, libraryIds, libraries, normalizedQuestion, limit);
        };
        try {
            KnowledgeSearchResponse result;
            if (cache.enabled()) {
                var revisions = searchMapper.findCacheRevisions(ownerAccountId, libraryIds);
                result = cache.getOrLoad(ownerAccountId, libraries, revisions, normalizedQuestion, limit,
                        use -> attempt.cacheUse = use, load);
            } else {
                result = load.get();
            }
            attempt.matched = !result.records().isEmpty();
            attempt.succeeded = true;
            return result;
        } finally {
            UUID libraryId = libraryIds.size() == 1 ? libraryIds.getFirst() : null;
            metrics.record(ownerAccountId, libraryId, source, attempt.cacheUse, attempt.succeeded, attempt.matched,
                    attempt.recalled, started);
        }
    }

    private KnowledgeSearchResponse retrieve(UUID ownerAccountId, List<UUID> knowledgeBaseIds,
                                             List<KnowledgeBaseResponse> libraries, String normalizedQuestion, int limit) {
        var publishedProfiles = documentMapper.selectList(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .select(KnowledgeDocumentEntity::getKnowledgeBaseId, KnowledgeDocumentEntity::getEmbeddingProvider, KnowledgeDocumentEntity::getEmbeddingModel,
                        KnowledgeDocumentEntity::getEmbeddingDimensions, KnowledgeDocumentEntity::getEmbeddingInputVersion)
                .in(KnowledgeDocumentEntity::getKnowledgeBaseId, knowledgeBaseIds)
                .isNotNull(KnowledgeDocumentEntity::getIndexedAt)
                .groupBy(KnowledgeDocumentEntity::getKnowledgeBaseId, KnowledgeDocumentEntity::getEmbeddingProvider,
                        KnowledgeDocumentEntity::getEmbeddingModel, KnowledgeDocumentEntity::getEmbeddingDimensions,
                        KnowledgeDocumentEntity::getEmbeddingInputVersion));
        if (publishedProfiles.isEmpty()) {
            return new KnowledgeSearchResponse(List.of());
        }

        var publishedByLibrary = publishedProfiles.stream()
                .collect(Collectors.groupingBy(KnowledgeDocumentEntity::getKnowledgeBaseId));
        var scopes = new LinkedHashMap<SearchScope, List<UUID>>();
        for (var library : libraries) {
            var publishedInLibrary = publishedByLibrary.get(library.id());
            if (publishedInLibrary == null) {
                continue;
            }
            var profile = library.indexSettings().embeddingProfile();
            var inputVersions = publishedInLibrary.stream()
                    .filter(published -> profile.provider().equals(published.getEmbeddingProvider())
                            && profile.model().equals(published.getEmbeddingModel())
                            && Objects.equals(profile.dimensions(), published.getEmbeddingDimensions()))
                    .map(KnowledgeDocumentEntity::getEmbeddingInputVersion)
                    .distinct().sorted().toList();
            if (inputVersions.isEmpty()) {
                throw new ApiException(HttpStatus.CONFLICT, CommonApiCode.CONFLICT,
                        "知识库的索引模型与当前配置不匹配，请重建索引后检索");
            }
            for (int version : inputVersions) {
                scopes.computeIfAbsent(new SearchScope(profile, version), key -> new ArrayList<>()).add(library.id());
            }
        }

        String vectorSchema = searchMapper.findVectorExtensionSchema();
        if (vectorSchema == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                    "PostgreSQL 向量扩展暂不可用");
        }

        try {
            return new KnowledgeSearchResponse(retriever.retrieve(ownerAccountId, scopes, normalizedQuestion, limit, vectorSchema));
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
        return normalized;
    }

    private static final class SearchAttempt {
        private CacheUse cacheUse = CacheUse.SKIPPED;
        private boolean succeeded;
        private boolean matched;
        private boolean recalled;
    }
}
