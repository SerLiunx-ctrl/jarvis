package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 注册和查询当前账号时返回的账号信息。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "账号信息")
public record AccountResponse(
        @Schema(description = "账号唯一标识") UUID id,
        @Schema(description = "用户名") String username,
        @Schema(description = "账号创建时间") OffsetDateTime createdAt) {
}
