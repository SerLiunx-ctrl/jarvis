package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentChunkMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentChunkService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * 校验文档访问权限，并按页读取已发布的文档切片。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Service
public class KnowledgeDocumentChunkServiceImpl implements KnowledgeDocumentChunkService {

    private final KnowledgeDocumentService documentService;
    private final KnowledgeDocumentChunkMapper chunkMapper;

    /**
     * 创建负责文档归属校验和切片分页查询的服务。
     *
     * @param documentService 负责校验知识库及文档归属的服务
     * @param chunkMapper 用于按页读取文档切片的 Mapper
     */
    public KnowledgeDocumentChunkServiceImpl(KnowledgeDocumentService documentService,
                                             KnowledgeDocumentChunkMapper chunkMapper) {
        this.documentService = documentService;
        this.chunkMapper = chunkMapper;
    }

    /**
     * 校验文档归属，按页读取最近一次成功发布的切片正文与来源字段。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 文档标识
     * @param query 分页参数
     * @return 带切片总数的分页结果，文档从未成功索引时返回空页
     * @throws KnowledgeApiException 指定知识库不属于当前账号或文档不存在时抛出
     */
    @Override
    public PageResult<KnowledgeDocumentChunkResponse> list(
            UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId, PageQuery query) {
        var document = documentService.find(ownerAccountId, knowledgeBaseId, documentId);
        if (document.indexedAt() == null || "ARCHIVED".equals(document.reviewState())) {
            return new PageResult<>(List.of(), query.page(), query.size(), 0);
        }

        var result = chunkMapper.selectPage(new Page<>(query.page(), query.size()),
                Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                        .select(KnowledgeDocumentChunkEntity::getId, KnowledgeDocumentChunkEntity::getDocumentId,
                                KnowledgeDocumentChunkEntity::getChunkIndex, KnowledgeDocumentChunkEntity::getContent,
                                KnowledgeDocumentChunkEntity::getHeadingPath, KnowledgeDocumentChunkEntity::getCreatedAt,
                                KnowledgeDocumentChunkEntity::getPageNumber, KnowledgeDocumentChunkEntity::getSheetName,
                                KnowledgeDocumentChunkEntity::getCellRange)
                        .eq(KnowledgeDocumentChunkEntity::getDocumentId, document.id())
                        .eq(KnowledgeDocumentChunkEntity::getDisabled, false)
                        .orderByAsc(KnowledgeDocumentChunkEntity::getChunkIndex, KnowledgeDocumentChunkEntity::getId));
        var records = result.getRecords().stream().map(KnowledgeDocumentChunkServiceImpl::toResponse).toList();
        return new PageResult<>(records, result.getCurrent(), result.getSize(), result.getTotal());
    }

    private static KnowledgeDocumentChunkResponse toResponse(KnowledgeDocumentChunkEntity chunk) {
        return new KnowledgeDocumentChunkResponse(chunk.getId(), chunk.getDocumentId(), chunk.getChunkIndex(),
                chunk.getContent(), chunk.getHeadingPath(), chunk.getCreatedAt(),
                chunk.getPageNumber(), chunk.getSheetName(), chunk.getCellRange());
    }
}
