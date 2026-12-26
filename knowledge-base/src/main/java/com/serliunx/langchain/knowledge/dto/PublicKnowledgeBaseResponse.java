package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 返回外部应用可查看的知识库标识和名称。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "应用可访问的知识库")
public record PublicKnowledgeBaseResponse(
        @Schema(description = "知识库标识") UUID id,
        @Schema(description = "知识库名称") String name) {
}
