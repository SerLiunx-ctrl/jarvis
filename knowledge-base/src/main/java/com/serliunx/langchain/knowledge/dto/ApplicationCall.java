package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 返回已认证应用的一次请求摘要，省略凭据、输入和结果正文。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "应用调用记录")
public record ApplicationCall(
        @Schema(description = "请求标识") UUID id,
        @Schema(description = "应用标识") UUID appId,
        @Schema(description = "当前应用名称，删除后为空") String appName,
        @Schema(description = "涉及的知识库标识") List<UUID> knowledgeBaseIds,
        @Schema(description = "请求方法和固定路径，或 MCP 工具名称") String operation,
        @Schema(description = "HTTP 响应状态") int httpStatus,
        @Schema(description = "调用结果，包含 MCP 工具执行状态") boolean success,
        @Schema(description = "服务端耗时，毫秒") long elapsedMs,
        @Schema(description = "调用时间") OffsetDateTime createdAt) {
}
