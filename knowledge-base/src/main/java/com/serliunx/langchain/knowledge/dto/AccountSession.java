package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * 展示可撤销的登录会话，不包含访问令牌或其摘要。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "当前有效的登录会话")
public record AccountSession(
        @Schema(description = "会话标识，仅用于撤销，不能用于认证") UUID sessionId,
        @Schema(description = "是否为当前请求使用的会话") boolean current,
        @Schema(description = "签发时间") Instant issuedAt,
        @Schema(description = "过期时间") Instant expiresAt) {}
