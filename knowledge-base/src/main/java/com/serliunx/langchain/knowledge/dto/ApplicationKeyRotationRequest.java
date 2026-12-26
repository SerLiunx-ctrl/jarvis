package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 指定需要重新签发密钥的应用。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "轮换应用密钥请求")
public record ApplicationKeyRotationRequest(
        @Schema(description = "应用标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID appId) {
}
