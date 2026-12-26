package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;

import java.util.UUID;

/**
 * 定义账号所属知识库内的文档切片分页查询操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public interface KnowledgeDocumentChunkService {

    /**
     * 查询指定知识库内最近一次成功发布的文档切片，按切片顺序编号和标识升序排列。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 文档标识
     * @param query 分页参数
     * @return 切片分页结果，文档从未成功索引时返回空页
     * @throws KnowledgeApiException 指定知识库不属于当前账号或文档不存在时抛出
     */
    PageResult<KnowledgeDocumentChunkResponse> list(
            UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId, PageQuery query);
}
