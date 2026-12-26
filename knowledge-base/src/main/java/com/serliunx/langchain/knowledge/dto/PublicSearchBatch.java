package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 组合最多十个独立问题，响应按提交顺序返回。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "批量检索请求")
public record PublicSearchBatch(
        @Schema(description = "1 至 10 项，所有知识库均须有检索权限", requiredMode = Schema.RequiredMode.REQUIRED)
        List<KnowledgeSearchRequest> queries) {
}
