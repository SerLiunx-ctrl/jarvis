package com.serliunx.langchain.framework.security.session;

import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;

/**
 * 从 Spring Security 的当前请求上下文读取已认证的会话信息。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class SessionContext {

    private SessionContext() {
    }

    /**
     * 读取当前已认证 Bearer 会话的账号标识。
     *
     * @return 会话所属账号的 UUID
     * @throws InvalidBearerTokenException 当前上下文没有有效的 Bearer 会话时抛出
     */
    public static UUID requireAccountId() {
        return accountId(requireAuthentication());
    }

    /** 读取已校验令牌对应的随机会话标识，供账号会话列表标记当前登录。 */
    public static UUID requireSessionId() {
        Object id = requireAuthentication().getTokenAttributes().get("sessionId");
        if (!(id instanceof String value)) {
            throw invalidSession();
        }
        return UUID.fromString(value);
    }

    /**
     * 读取当前已认证 Bearer 会话的原始令牌，用于撤销当前会话。
     *
     * @return 当前请求使用的访问令牌
     * @throws InvalidBearerTokenException 当前上下文没有有效的 Bearer 会话时抛出
     */
    public static String requireAccessToken() {
        BearerTokenAuthentication authentication = requireAuthentication();
        accountId(authentication);
        return authentication.getToken().getTokenValue();
    }

    private static BearerTokenAuthentication requireAuthentication() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof BearerTokenAuthentication authentication
                && authentication.isAuthenticated()) {
            return authentication;
        }
        throw invalidSession();
    }

    private static UUID accountId(BearerTokenAuthentication authentication) {
        String subject = authentication.getName();
        UUID accountId;
        try {
            accountId = UUID.fromString(subject);
        } catch (IllegalArgumentException | NullPointerException ignored) {
            throw invalidSession();
        }
        if (!accountId.toString().equals(subject)) {
            throw invalidSession();
        }
        return accountId;
    }

    private static InvalidBearerTokenException invalidSession() {
        return new InvalidBearerTokenException("访问令牌无效或已过期");
    }
}
