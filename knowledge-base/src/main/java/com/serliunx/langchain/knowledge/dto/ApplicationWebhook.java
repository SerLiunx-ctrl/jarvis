package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * 定义应用事件订阅的输入、配置摘要与一次性密钥响应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class ApplicationWebhook {

    private ApplicationWebhook() {
    }

    public enum Event { DOCUMENT_UPDATED, INDEX_COMPLETED, INDEX_FAILED, REBUILD_COMPLETED }

    @Schema(description = "替换订阅并重新签发签名密钥")
    public record Request(
            @Schema(description = "应用标识") UUID appId,
            @Schema(description = "回调地址，须使用服务端已允许的 HTTPS 主机") String url,
            @Schema(description = "订阅的事件，至少一项") Set<Event> events) {
    }

    @Schema(description = "应用订阅，无订阅时地址为空")
    public record Settings(
            @Schema(description = "回调地址") String url,
            @Schema(description = "订阅事件") Set<Event> events,
            @Schema(description = "正在排队或重试的事件数") long pending,
            @Schema(description = "近七天内已成功送达的事件数") long delivered,
            @Schema(description = "近七天内已耗尽重试次数的事件数") long failed,
            @Schema(description = "最后一次投递时间") OffsetDateTime lastAttemptAt) {
    }

    @Schema(description = "新签发的签名密钥")
    public record Created(@Schema(description = "供接收方验证 HMAC 签名，仅此一次显示") String secret) {

        /** 返回不含密钥的安全字符串。 */
        @Override
        public String toString() {
            return "Created[签名密钥已隐藏]";
        }
    }
}
