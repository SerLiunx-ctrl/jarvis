package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy.Permission;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.PublicChunkContext;
import com.serliunx.langchain.knowledge.mapper.ApplicationContentMapper;
import org.springframework.core.io.InputStreamSource;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.entity.ApplicationGrantEntity;
import com.serliunx.langchain.knowledge.mapper.ApplicationGrantMapper;
import com.serliunx.langchain.knowledge.mapper.ApplicationMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentChunkService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
import com.serliunx.langchain.knowledge.service.KnowledgeOpenApiService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 在应用授权范围内复用平台业务，并在写入事务内保持授权有效。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Service
public class KnowledgeOpenApiServiceImpl implements KnowledgeOpenApiService {

    private final ApplicationService applications;
    private final ApplicationMapper applicationMapper;
    private final ApplicationGrantMapper grantMapper;
    private final KnowledgeBaseService knowledgeBases;
    private final KnowledgeDocumentService documents;
    private final KnowledgeDocumentChunkService chunks;
    private final KnowledgeSearchService searchService;
    private final KnowledgeSearchMapper searchMapper;
    private final ApplicationContentMapper contentMapper;
    private final AccessPolicyService access;
    private final ApplicationGuard guard;

    /**
     * 创建开放接口的授权和业务协调服务。
     *
     * @param applications 用于查询当前应用的访问范围
     * @param applicationMapper 用于锁定应用与授权目标
     * @param grantMapper 用于记录新建知识库的应用授权
     * @param knowledgeBases 平台知识库业务
     * @param documents 平台文档业务
     * @param chunks 平台切片业务
     * @param searchService 平台知识库检索业务
     * @param searchMapper 校验多问题批量检索期间各知识库的发布版本
     * @param contentMapper 上下文及上传幂等映射
     * @param access 应用所属账号的开放能力上限
     * @param guard 应用文档范围校验
     */
    public KnowledgeOpenApiServiceImpl(ApplicationService applications, ApplicationMapper applicationMapper,
                                       ApplicationGrantMapper grantMapper, KnowledgeBaseService knowledgeBases,
                                       KnowledgeDocumentService documents, KnowledgeDocumentChunkService chunks,
                                       KnowledgeSearchService searchService, ApplicationContentMapper contentMapper,
                                       AccessPolicyService access, ApplicationGuard guard, KnowledgeSearchMapper searchMapper) {
        this.searchMapper = searchMapper;
        this.guard = guard;
        this.access = access;
        this.contentMapper = contentMapper;
        this.applications = applications;
        this.applicationMapper = applicationMapper;
        this.grantMapper = grantMapper;
        this.knowledgeBases = knowledgeBases;
        this.documents = documents;
        this.chunks = chunks;
        this.searchService = searchService;
    }

    /**
     * 在同一事务中创建知识库并写入创建应用的授权。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeBaseResponse create(ApplicationPrincipal principal, KnowledgeBaseRequest settings) {
        lockApplication(principal);
        var scope = ApplicationPermissionScope.from(access.permissions(principal.ownerAccountId()));
        if (!scope.create() || !applicationMapper.allowsCreate(principal.appId(), principal.ownerAccountId())) {
            throw new KnowledgeApiException(HttpStatus.FORBIDDEN, ApplicationApiCode.CREATE_DENIED, "应用未获建库权限");
        }
        var knowledgeBase = knowledgeBases.create(principal.ownerAccountId(), settings, List.of());
        principal.invocation().getKnowledgeBaseIds().add(knowledgeBase.id());
        var grant = new ApplicationGrantEntity();
        grant.setApplicationId(principal.appId());
        grant.setKnowledgeBaseId(knowledgeBase.id());
        grant.setPermissions(scope.mask());
        grantMapper.insert(grant);
        return knowledgeBase;
    }

    /**
     * 在一致的数据库快照中核验授权并读取知识库详情。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeBaseResponse find(ApplicationPrincipal principal, UUID knowledgeBaseId) {
        applications.requireKnowledgeBase(principal, knowledgeBaseId, null);
        return knowledgeBases.find(principal.ownerAccountId(), knowledgeBaseId);
    }

    /**
     * 锁定授权范围并修改知识库资料。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeBaseResponse update(ApplicationPrincipal principal, UUID knowledgeBaseId, KnowledgeBaseRequest settings) {
        lockKnowledgeBase(principal, knowledgeBaseId, true, Permission.MANAGE);
        return knowledgeBases.update(principal.ownerAccountId(), knowledgeBaseId, settings, null);
    }

    /**
     * 锁定授权范围并调用知识库删除流程。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(ApplicationPrincipal principal, UUID knowledgeBaseId) {
        lockKnowledgeBase(principal, knowledgeBaseId, true, Permission.MANAGE);
        knowledgeBases.delete(principal.ownerAccountId(), knowledgeBaseId);
    }

    /**
     * 在应用授权保持有效的事务内写入文档。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeDocumentResponse upload(ApplicationPrincipal principal, UUID knowledgeBaseId, String fileName,
                                            long sizeBytes, InputStreamSource content, Integer chunkSizeCharacters,
                                            Integer chunkOverlapCharacters, String idempotencyKey) {
        lockKnowledgeBase(principal, knowledgeBaseId, false, Permission.UPLOAD);
        byte[] hash = null;
        if (idempotencyKey != null) {
            if (!idempotencyKey.matches("[A-Za-z0-9_.:-]{1,128}")) {
                throw invalid("Idempotency-Key 应为 1 至 128 个字母、数字或 _ . : -");
            }
            hash = fingerprint(content, fileName, chunkSizeCharacters, chunkOverlapCharacters);
            var previous = contentMapper.previous(principal.appId(), knowledgeBaseId, idempotencyKey);
            if (previous != null) {
                guard.require(principal,knowledgeBaseId,previous.documentId());
                if (!MessageDigest.isEqual(hash, previous.requestHash())) {
                    throw new KnowledgeApiException(HttpStatus.CONFLICT, ApplicationApiCode.IDEMPOTENCY_CONFLICT,
                            "该幂等键已用于其他上传内容或参数");
                }
                return documents.find(principal.ownerAccountId(), knowledgeBaseId, previous.documentId());
            }
        }
        try (var stream = content.getInputStream()) {
            var document = documents.upload(principal.ownerAccountId(), knowledgeBaseId, fileName, sizeBytes, stream,
                    chunkSizeCharacters, chunkOverlapCharacters);
            guard.includeUpload(principal.appId(),knowledgeBaseId,document.id());
            if (idempotencyKey != null) {
                contentMapper.remember(principal.appId(), knowledgeBaseId, idempotencyKey, hash, document.id());
            }
            return document;
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败", e);
        }
    }

    private static byte[] fingerprint(InputStreamSource source, String name, Integer size, Integer overlap) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update((size + ":" + overlap + ":" + name + "\0").getBytes(StandardCharsets.UTF_8));
            try (var input = new DigestInputStream(source.getInputStream(), digest)) {
                input.transferTo(OutputStream.nullOutputStream());
            }
            return digest.digest();
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法计算上传摘要", e);
        }
    }

    /**
     * 在一致的数据库快照中核验授权并读取文档分页。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeDocumentResponse> listDocuments(ApplicationPrincipal principal, UUID knowledgeBaseId,
                                                               PageQuery pagination) {
        applications.requireKnowledgeBase(principal, knowledgeBaseId, Permission.READ_DOCUMENTS);
        return guard.list(principal.appId(),knowledgeBaseId,pagination);
    }

    /**
     * 在一致的数据库快照中核验授权并读取文档详情。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeDocumentResponse findDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId) {
        applications.requireKnowledgeBase(principal, knowledgeBaseId, Permission.READ_DOCUMENTS);
        guard.require(principal,knowledgeBaseId,documentId);
        return documents.find(principal.ownerAccountId(), knowledgeBaseId, documentId);
    }

    /**
     * 在应用授权和知识库对外访问状态保持有效的事务内提交索引任务。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeDocumentResponse reindexDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId) {
        lockKnowledgeBase(principal, knowledgeBaseId, false, Permission.MANAGE);
        guard.require(principal,knowledgeBaseId,documentId);
        return documents.reindex(principal.ownerAccountId(), knowledgeBaseId, documentId);
    }

    /**
     * 在应用授权保持有效的事务内删除文档。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId) {
        lockKnowledgeBase(principal, knowledgeBaseId, false, Permission.DELETE_DOCUMENTS);
        guard.require(principal,knowledgeBaseId,documentId);
        documents.delete(principal.ownerAccountId(), knowledgeBaseId, documentId);
    }

    /**
     * 在一致的数据库快照中核验授权并读取文档切片分页。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeDocumentChunkResponse> listChunks(ApplicationPrincipal principal, UUID knowledgeBaseId,
                                                                 UUID documentId, PageQuery pagination) {
        applications.requireKnowledgeBase(principal, knowledgeBaseId, Permission.READ_DOCUMENTS);
        guard.requirePublished(principal,knowledgeBaseId,documentId);
        return chunks.list(principal.ownerAccountId(), knowledgeBaseId, documentId, pagination);
    }

    /**
     * 在获取检索结果前后分别核验应用授权。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeSearchResponse search(ApplicationPrincipal principal, KnowledgeSearchRequest request) {
        return execute(principal, List.of(request), "open:search").getFirst();
    }

    /** 批量核验权限后再按请求顺序执行，返回结果前再次校验，防止长查询期间授权失效。 */
    @Override
    public List<KnowledgeSearchResponse> batch(ApplicationPrincipal principal, List<KnowledgeSearchRequest> requests) {
        return execute(principal, requests, "open:search:batch");
    }

    private List<KnowledgeSearchResponse> execute(ApplicationPrincipal principal,
                                                  List<KnowledgeSearchRequest> requests, String permission) {
        if (requests == null || requests.isEmpty() || requests.size() > 10 || requests.stream().anyMatch(Objects::isNull)) {
            throw invalid("批量检索须提供 1 至 10 个有效请求");
        }
        var ids = requests.stream().flatMap(request -> request.requireKnowledgeBaseIds().stream()).distinct().toList();
        ids.forEach(id -> applications.requireKnowledgeBase(principal, id, Permission.SEARCH));
        var rules = guard.rules(principal.appId(),ids);
        // 单个问题由检索服务核对版本，多问题还需保护前面已完成的命中。
        var batchRevisions = requests.size() > 1 ? searchMapper.findCacheRevisions(principal.ownerAccountId(), ids) : null;
        var results = requests.stream().map(request -> {
            var result = searchService.searchApplication(principal.ownerAccountId(),request,rules.strategy(),rules.scopes());
            var audit = principal.invocation();
            audit.getSearchIds().add(result.requestId());
            audit.getStages().add(new com.serliunx.langchain.knowledge.dto.ApplicationControls.Stage(
                    "检索 · " + result.cache(),result.elapsedMs()));
            if (result.cache()!=com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.CacheUse.HIT) {
                result.trace().forEach(t -> audit.getStages().add(new com.serliunx.langchain.knowledge.dto.ApplicationControls.Stage(
                        t.channel(),t.elapsedMs())));
                result.diagnostics().forEach(d -> audit.getStages().add(new com.serliunx.langchain.knowledge.dto.ApplicationControls.Stage(
                        d.channel(),d.elapsedMs())));
            }
            return result;
        }).toList();
        if (!rules.equals(guard.rules(principal.appId(),ids))) {
            throw com.serliunx.langchain.knowledge.service.AdministrationCode.CONFLICT.error("应用访问范围或检索策略已变化，请重试");
        }
        access.require(principal.ownerAccountId(), permission);
        ids.forEach(id -> applications.requireKnowledgeBase(principal, id, Permission.SEARCH));
        // 缓存与平台共享，仅对公开响应按逐库查看权限移除扩展原文，不修改缓存对象。
        Map<UUID, Boolean> mayRead = new HashMap<>();
        boolean allowContext = access.allowed(principal.ownerAccountId(), "open:chunk:context");
        if (batchRevisions != null && (batchRevisions.size() != ids.size()
                || !batchRevisions.equals(searchMapper.findCacheRevisions(principal.ownerAccountId(), ids)))) {
            throw new KnowledgeApiException(HttpStatus.CONFLICT, CommonApiCode.CONFLICT, "批量检索期间知识库内容或有效范围发生变化，请重试");
        }
        return results.stream().map(result -> visibleContext(principal, result, mayRead, allowContext)).toList();
    }

    private KnowledgeSearchResponse visibleContext(ApplicationPrincipal principal, KnowledgeSearchResponse result,
                                                   Map<UUID, Boolean> mayRead, boolean allowContext) {
        if (result.records().stream().noneMatch(hit -> !hit.context().isEmpty())) {
            return result;
        }
        var records = result.records().stream().map(hit -> {
            if (hit.context().isEmpty() || allowContext && mayRead.computeIfAbsent(hit.knowledgeBaseId(), id ->
                    applicationMapper.canAccessKnowledgeBase(principal.appId(), principal.ownerAccountId(), id,
                            Permission.READ_DOCUMENTS.mask()))) {
                return hit;
            }
            return hit.ranked(hit.score(), hit.ranks(), List.of());
        }).toList();
        return new KnowledgeSearchResponse(records, result.requestId(), result.elapsedMs(), result.cache(),
                result.libraries(), result.diagnostics(), result.trace());
    }

    /** 与授权校验共享数据库快照，返回同文档的可见相邻切片。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PublicChunkContext context(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId,
                                      UUID chunkId, int window) {
        applications.requireKnowledgeBase(principal, knowledgeBaseId, Permission.READ_DOCUMENTS);
        guard.requirePublished(principal,knowledgeBaseId,documentId);
        if (window < 0 || window > 5) {
            throw invalid("上下文窗口须在 0 至 5 之间");
        }
        var rows = contentMapper.context(principal.ownerAccountId(), knowledgeBaseId, documentId, chunkId, window);
        if (rows.isEmpty()) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, ApplicationApiCode.CHUNK_NOT_FOUND, "原文切片不存在");
        }
        return new PublicChunkContext(knowledgeBaseId, documentId, chunkId, rows.stream().map(c ->
                new KnowledgeDocumentChunkResponse(c.getId(), c.getDocumentId(), c.getChunkIndex(), c.getContent(),
                        c.getHeadingPath(), c.getCreatedAt(), c.getPageNumber(), c.getSheetName(), c.getCellRange())).toList());
    }

    private static KnowledgeApiException invalid(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    private void lockApplication(ApplicationPrincipal principal) {
        if (!Boolean.TRUE.equals(applicationMapper.lockEnabledApplication(principal.appId(), principal.ownerAccountId()))) {
            throw new KnowledgeApiException(HttpStatus.UNAUTHORIZED, ApplicationApiCode.INVALID_CREDENTIALS,
                    "应用凭据无效");
        }
    }

    private void lockKnowledgeBase(ApplicationPrincipal principal, UUID knowledgeBaseId, boolean changeKnowledgeBase,
                                   Permission permission) {
        principal.invocation().getKnowledgeBaseIds().add(knowledgeBaseId);
        // 先与应用授权修改事务同步，再在 READ COMMITTED 的新语句中检查授权关系。
        lockApplication(principal);
        if (changeKnowledgeBase) guard.requireUnrestricted(principal.appId(),knowledgeBaseId);
        Boolean authorized = changeKnowledgeBase
                ? applicationMapper.lockKnowledgeBaseForUpdate(principal.appId(), principal.ownerAccountId(), knowledgeBaseId)
                : applicationMapper.lockKnowledgeBaseForDocumentWrite(principal.appId(), principal.ownerAccountId(),
                        knowledgeBaseId, permission.mask());
        if (!Boolean.TRUE.equals(authorized)) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,
                    "知识库不存在");
        }
    }
}
