package com.serliunx.langchain.framework.security.session;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OAuth2IntrospectionException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;

import static java.nio.charset.StandardCharsets.US_ASCII;

/**
 * 签发、校验和撤销 Redis 会话，并仅将令牌的 SHA-256 摘要写入 Redis 键。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class SessionService implements OpaqueTokenIntrospector {

    private static final int TOKEN_BYTES = 32;
    private static final int TOKEN_LENGTH = 43;
    private static final int MAX_ISSUE_ATTEMPTS = 3;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder TOKEN_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder TOKEN_DECODER = Base64.getUrlDecoder();

    private final StringRedisTemplate redis;
    private final String keyPrefix;
    private final Duration ttl;

    SessionService(StringRedisTemplate redis, SessionProperties properties) {
        this.redis = redis;
        this.keyPrefix = properties.keyPrefix();
        this.ttl = Duration.ofSeconds(properties.ttl().getSeconds());
    }

    /**
     * 为指定账号签发随机 Bearer 令牌，并原子写入 Redis 会话和有效期。
     *
     * @param accountId 会话所属账号标识
     * @return 已签发的访问令牌和有效期
     * @throws NullPointerException 账号标识为 {@code null} 时抛出
     * @throws SessionStoreUnavailableException 未能写入会话时抛出
     */
    public IssuedSession issue(UUID accountId) {
        String subject = Objects.requireNonNull(accountId, "账号标识不能为空").toString();
        var randomBytes = new byte[TOKEN_BYTES];
        try {
            for (int attempt = 0; attempt < MAX_ISSUE_ATTEMPTS; attempt++) {
                RANDOM.nextBytes(randomBytes);
                String token = TOKEN_ENCODER.encodeToString(randomBytes);
                Boolean stored = redis.opsForValue().setIfAbsent(key(token), subject, ttl);
                if (Boolean.TRUE.equals(stored)) {
                    return new IssuedSession(token, "Bearer", ttl.getSeconds());
                }
                if (stored == null) {
                    throw new SessionStoreUnavailableException();
                }
            }
        } catch (DataAccessException exception) {
            throw new SessionStoreUnavailableException(exception);
        }
        throw new SessionStoreUnavailableException();
    }

    /**
     * 校验令牌格式并读取未过期的 Redis 会话，将所属账号标识作为认证主体。
     *
     * @param token 客户端提交的 Bearer 令牌
     * @return 认证主体，其名称和 {@code sub} 属性为账号标识
     * @throws BadOpaqueTokenException 令牌格式无效、会话不存在或已过期时抛出
     * @throws OAuth2IntrospectionException 会话存储不可用时抛出
     */
    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        if (!hasValidFormat(token)) {
            throw invalidToken();
        }

        String accountId;
        try {
            accountId = redis.opsForValue().get(key(token));
        } catch (DataAccessException exception) {
            var unavailable = new SessionStoreUnavailableException(exception);
            throw new OAuth2IntrospectionException(unavailable.getMessage(), unavailable);
        }
        if (!isAccountId(accountId)) {
            throw invalidToken();
        }
        return new DefaultOAuth2AuthenticatedPrincipal(accountId, Map.of("sub", accountId), List.of());
    }

    /**
     * 撤销指定令牌的会话。令牌格式无效或会话不存在时，视为已撤销。
     *
     * @param accessToken 待撤销的访问令牌
     * @throws SessionStoreUnavailableException 未能确认会话已撤销时抛出
     */
    public void revoke(String accessToken) {
        if (!hasValidFormat(accessToken)) {
            return;
        }
        try {
            if (redis.delete(key(accessToken)) == null) {
                throw new SessionStoreUnavailableException();
            }
        } catch (DataAccessException exception) {
            throw new SessionStoreUnavailableException(exception);
        }
    }

    private String key(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(US_ASCII));
            return keyPrefix + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前运行环境不支持 SHA-256", exception);
        }
    }

    private static boolean hasValidFormat(String token) {
        if (token == null || token.length() != TOKEN_LENGTH) {
            return false;
        }
        try {
            byte[] bytes = TOKEN_DECODER.decode(token);
            return bytes.length == TOKEN_BYTES && TOKEN_ENCODER.encodeToString(bytes).equals(token);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static boolean isAccountId(String accountId) {
        if (accountId == null) {
            return false;
        }
        try {
            return UUID.fromString(accountId).toString().equals(accountId);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static BadOpaqueTokenException invalidToken() {
        return new BadOpaqueTokenException("访问令牌无效或已过期");
    }
}
