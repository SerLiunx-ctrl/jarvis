package com.serliunx.langchain.framework.security.session;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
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

    // 摘要键仅定位账号和会话。账号有序集合是会话的授权依据，整体删除即可使所有旧令牌失效。
    private static final DefaultRedisScript<Long> ISSUE = new DefaultRedisScript<>("""
            local clock = redis.call('TIME')
            local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
            if not redis.call('SET', KEYS[1], ARGV[1] .. ':' .. ARGV[2], 'NX', 'PX', ARGV[3]) then
                return 0
            end
            redis.call('SET', KEYS[3], now, 'PX', ARGV[3])
            redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now)
            redis.call('ZADD', KEYS[2], now + ARGV[3], ARGV[2])
            if redis.call('PTTL', KEYS[2]) < tonumber(ARGV[3]) then
                redis.call('PEXPIRE', KEYS[2], ARGV[3])
            end
            return 1
            """, Long.class);
    private static final DefaultRedisScript<String> VERIFY = new DefaultRedisScript<>("""
            local entry = redis.call('GET', KEYS[1])
            if not entry or string.len(entry) ~= 73 then return nil end
            local account, id = string.sub(entry, 1, 36), string.sub(entry, 38)
            local index = ARGV[1] .. account
            if ARGV[2] == 'revoke' then
                redis.call('ZREM', index, id)
                redis.call('DEL', KEYS[1], index .. ':' .. id)
            elseif not redis.call('ZSCORE', index, id) then
                return nil
            end
            return entry
            """, String.class);
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> LIST = new DefaultRedisScript<>("""
            local clock = redis.call('TIME')
            local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
            local result = {tostring(redis.call('ZCARD', KEYS[1]))}
            local page = redis.call('ZREVRANGE', KEYS[1], ARGV[1], ARGV[2], 'WITHSCORES')
            for i = 1, #page, 2 do
                local issued = redis.call('GET', KEYS[1] .. ':' .. page[i])
                if issued then table.insert(result, page[i] .. ':' .. issued .. ':' .. page[i+1]) end
            end
            return result
            """, List.class);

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
                var id = UUID.randomUUID().toString();
                String index = accountKey(accountId);
                Long stored = redis.execute(ISSUE, List.of(key(token), index, index + ":" + id),
                        subject, id, Long.toString(ttl.toMillis()));
                if (Long.valueOf(1).equals(stored)) {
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

        String entry;
        try {
            entry = redis.execute(VERIFY, List.of(key(token)), keyPrefix + "account:", "verify");
        } catch (DataAccessException exception) {
            var unavailable = new SessionStoreUnavailableException(exception);
            throw new OAuth2IntrospectionException(unavailable.getMessage(), unavailable);
        }
        if (entry == null || !isAccountId(entry.substring(0, 36)) || !isAccountId(entry.substring(37))) {
            throw invalidToken();
        }
        String accountId = entry.substring(0, 36);
        return new DefaultOAuth2AuthenticatedPrincipal(accountId,
                Map.of("sub", accountId, "sessionId", entry.substring(37)), List.of());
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
            redis.execute(VERIFY, List.of(key(accessToken)), keyPrefix + "account:", "revoke");
        } catch (DataAccessException exception) {
            throw new SessionStoreUnavailableException(exception);
        }
    }

    /** 分页读取指定账号的活动会话，只返回随机会话标识和时间，不返回令牌及其摘要。 */
    public SessionPage list(UUID accountId, long offset, int size) {
        if (offset < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("会话分页范围无效");
        }
        try {
            List<?> rows = redis.execute(LIST, List.of(accountKey(accountId)),
                    Long.toString(offset), Long.toString(Math.addExact(offset, size - 1L)));
            if (rows == null || rows.isEmpty()) {
                throw new SessionStoreUnavailableException();
            }
            var records = new ArrayList<ActiveSession>();
            for (int i = 1; i < rows.size(); i++) {
                String[] data = rows.get(i).toString().split(":");
                records.add(new ActiveSession(UUID.fromString(data[0]), Instant.ofEpochMilli(Long.parseLong(data[1])),
                        Instant.ofEpochMilli(Long.parseLong(data[2]))));
            }
            return new SessionPage(Long.parseLong(rows.getFirst().toString()), List.copyOf(records));
        } catch (DataAccessException exception) {
            throw new SessionStoreUnavailableException(exception);
        }
    }

    /** 仅从指定账号的授权集合移除该会话，重复撤销无副作用。 */
    public void revoke(UUID accountId, UUID sessionId) {
        try {
            if (redis.opsForZSet().remove(accountKey(accountId), sessionId.toString()) == null) {
                throw new SessionStoreUnavailableException();
            }
        } catch (DataAccessException exception) {
            throw new SessionStoreUnavailableException(exception);
        }
    }

    /** 原子撤销该账号的所有会话，失效的摘要定位键随原有效期自动清理。 */
    public void revokeAll(UUID accountId) {
        try {
            if (redis.delete(accountKey(accountId)) == null) {
                throw new SessionStoreUnavailableException();
            }
        } catch (DataAccessException exception) {
            throw new SessionStoreUnavailableException(exception);
        }
    }

    /** 会话标识及有效时间段。 */
    public record ActiveSession(UUID sessionId, Instant issuedAt, Instant expiresAt) {}

    /** 同一时刻读取的会话总数及分页记录。 */
    public record SessionPage(long total, List<ActiveSession> records) {}

    private String accountKey(UUID accountId) {
        return keyPrefix + "account:" + Objects.requireNonNull(accountId);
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
