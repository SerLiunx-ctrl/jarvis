package com.serliunx.langchain.knowledge.dto;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 表示已通过密钥认证的应用及其所属账号。
 *
 * @param appId 应用标识
 * @param ownerAccountId 应用所属账号标识
 * @param requestsPerMinute 每分钟调用上限
 * @param dailyQuota 每天调用上限
 * @param invocation 当前请求使用的审计信息
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public record ApplicationPrincipal(UUID appId, UUID ownerAccountId, int requestsPerMinute, int dailyQuota,
                                   Invocation invocation) {

    /** 每次认证创建独立记录，避免请求之间共享操作信息。 */
    @lombok.Getter
    @lombok.Setter
    public static final class Invocation {
        private final Set<UUID> knowledgeBaseIds = new LinkedHashSet<>();
        private final UUID requestId = UUID.randomUUID();
        private final java.util.List<UUID> searchIds = new java.util.ArrayList<>();
        private final java.util.List<ApplicationControls.Stage> stages = new java.util.ArrayList<>();
        private UUID keyId;
        private String tool;
        private boolean failed;
    }
}
