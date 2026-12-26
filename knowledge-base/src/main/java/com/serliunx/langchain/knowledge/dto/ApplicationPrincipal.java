package com.serliunx.langchain.knowledge.dto;

import java.util.UUID;

/**
 * 表示已通过密钥认证的应用及其所属账号。
 *
 * @param appId 应用标识
 * @param ownerAccountId 应用所属账号标识
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public record ApplicationPrincipal(UUID appId, UUID ownerAccountId) {
}
