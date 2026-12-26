package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 返回创建或轮换应用时生成的一次性密钥及当前应用资料。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "应用资料与本次签发的应用密钥")
public record ApplicationCredentialsResponse(
        @Schema(description = "当前应用资料") ApplicationResponse application,
        @Schema(description = "本次签发的应用密钥，仅在创建或轮换成功时返回") String appKey) {

    /**
     * 提供可用于诊断的脱敏字符串表示。
     *
     * @return 隐去密钥的摘要
     */
    @Override
    public String toString() {
        return "ApplicationCredentialsResponse[应用密钥已隐藏]";
    }
}
