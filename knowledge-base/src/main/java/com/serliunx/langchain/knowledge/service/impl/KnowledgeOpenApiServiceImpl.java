package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.entity.ApplicationGrantEntity;
import com.serliunx.langchain.knowledge.mapper.ApplicationGrantMapper;
import com.serliunx.langchain.knowledge.mapper.ApplicationMapper;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;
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

import java.io.InputStream;
import java.util.List;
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
     */
    public KnowledgeOpenApiServiceImpl(ApplicationService applications, ApplicationMapper applicationMapper,
                                       ApplicationGrantMapper grantMapper, KnowledgeBaseService knowledgeBases,
                                       KnowledgeDocumentService documents, KnowledgeDocumentChunkService chunks,
                                       KnowledgeSearchService searchService) {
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
        var knowledgeBase = knowledgeBases.create(principal.ownerAccountId(), settings, List.of());
        var grant = new ApplicationGrantEntity();
        grant.setApplicationId(principal.appId());
        grant.setKnowledgeBaseId(knowledgeBase.id());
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
        applications.requireKnowledgeBase(principal, knowledgeBaseId);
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
        lockKnowledgeBase(principal, knowledgeBaseId, true);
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
        lockKnowledgeBase(principal, knowledgeBaseId, true);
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
                                            long sizeBytes, InputStream content, Integer chunkSizeCharacters,
                                            Integer chunkOverlapCharacters) {
        lockKnowledgeBase(principal, knowledgeBaseId, false);
        return documents.upload(principal.ownerAccountId(), knowledgeBaseId, fileName, sizeBytes, content,
                chunkSizeCharacters, chunkOverlapCharacters);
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
        applications.requireKnowledgeBase(principal, knowledgeBaseId);
        return documents.list(principal.ownerAccountId(), knowledgeBaseId, pagination, null, null, null);
    }

    /**
     * 在一致的数据库快照中核验授权并读取文档详情。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeDocumentResponse findDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId) {
        applications.requireKnowledgeBase(principal, knowledgeBaseId);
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
        lockKnowledgeBase(principal, knowledgeBaseId, false);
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
        lockKnowledgeBase(principal, knowledgeBaseId, false);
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
        applications.requireKnowledgeBase(principal, knowledgeBaseId);
        return chunks.list(principal.ownerAccountId(), knowledgeBaseId, documentId, pagination);
    }

    /**
     * 在获取检索结果前后分别核验应用授权。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeSearchResponse search(ApplicationPrincipal principal, KnowledgeSearchRequest request) {
        var knowledgeBaseIds = request.requireKnowledgeBaseIds();
        knowledgeBaseIds.forEach(id -> applications.requireKnowledgeBase(principal, id));
        var result = searchService.search(principal.ownerAccountId(), knowledgeBaseIds, request.question(), request.topK(), Source.OPEN_API);
        knowledgeBaseIds.forEach(id -> applications.requireKnowledgeBase(principal, id));
        return result;
    }

    private void lockApplication(ApplicationPrincipal principal) {
        if (!Boolean.TRUE.equals(applicationMapper.lockEnabledApplication(principal.appId(), principal.ownerAccountId()))) {
            throw new KnowledgeApiException(HttpStatus.UNAUTHORIZED, ApplicationApiCode.INVALID_CREDENTIALS,
                    "应用凭据无效");
        }
    }

    private void lockKnowledgeBase(ApplicationPrincipal principal, UUID knowledgeBaseId, boolean changeKnowledgeBase) {
        // 先与应用授权修改事务同步，再在 READ COMMITTED 的新语句中检查授权关系。
        lockApplication(principal);
        Boolean authorized = changeKnowledgeBase
                ? applicationMapper.lockKnowledgeBaseForUpdate(principal.appId(), principal.ownerAccountId(), knowledgeBaseId)
                : applicationMapper.lockKnowledgeBaseForDocumentWrite(principal.appId(), principal.ownerAccountId(),
                        knowledgeBaseId);
        if (!Boolean.TRUE.equals(authorized)) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,
                    "知识库不存在");
        }
    }
}
