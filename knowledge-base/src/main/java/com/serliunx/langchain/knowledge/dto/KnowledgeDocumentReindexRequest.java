package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.framework.common.web.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 指定需要重试索引或重建索引的知识库文档。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "单文档索引重试或重建请求")
public record KnowledgeDocumentReindexRequest(
        @Schema(description = "知识库标识", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
        String knowledgeBaseId,
        @Schema(description = "文档标识", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
        String documentId) {

    /**
     * 读取并校验必填的知识库标识。
     *
     * @return 知识库标识
     * @throws ApiException 缺少标识或标识格式无效时抛出
     */
    public UUID requireKnowledgeBaseId() {
        return KnowledgeRequestIds.requireKnowledgeBaseId(knowledgeBaseId);
    }

    /**
     * 读取并校验必填的文档标识。
     *
     * @return 文档标识
     * @throws ApiException 缺少标识或标识格式无效时抛出
     */
    public UUID requireDocumentId() {
        return KnowledgeRequestIds.requireId(documentId, "文档标识");
    }
}
