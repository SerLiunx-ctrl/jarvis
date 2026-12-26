package com.serliunx.langchain.framework.security.jwt;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

/**
 * 为指定账号签发 JWT 访问令牌。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class TokenService {

    private final JwtEncoder encoder;
    private final String issuer;
    private final List<String> audience;
    private final long expiresIn;

    TokenService(JwtEncoder encoder, JwtProperties properties) {
        this.encoder = encoder;
        this.issuer = properties.issuer();
        this.audience = List.of(properties.audience());
        this.expiresIn = properties.ttl().getSeconds();
    }

    /**
     * 以账号 ID 作为令牌主体并签发访问令牌。
     *
     * @param accountId 令牌关联的账号 ID
     * @return 已签发的访问令牌及其有效期
     * @throws NullPointerException 账号 ID 为 {@code null} 时抛出
     */
    public IssuedToken issue(UUID accountId) {
        Objects.requireNonNull(accountId, "账号 ID（accountId）不能为空");
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(accountId.toString())
                .audience(audience)
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(expiresIn))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, "Bearer", expiresIn);
    }
}
