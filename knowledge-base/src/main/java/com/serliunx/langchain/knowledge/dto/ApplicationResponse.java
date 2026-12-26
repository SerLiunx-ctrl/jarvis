package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 返回账号管理范围内的应用资料及其已绑定的知识库。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "应用资料")
public record ApplicationResponse(
        @Schema(description = "应用标识") UUID appId,
        @Schema(description = "应用名称") String name,
        @Schema(description = "应用是否启用") boolean enabled,
        @Schema(description = "应用创建时间") OffsetDateTime createdAt,
        @Schema(description = "应用绑定的知识库标识") List<UUID> knowledgeBaseIds) {
}
