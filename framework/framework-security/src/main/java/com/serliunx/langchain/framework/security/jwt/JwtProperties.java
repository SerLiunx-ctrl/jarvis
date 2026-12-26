package com.serliunx.langchain.framework.security.jwt;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

/**
 * 绑定访问令牌的签发与校验配置。
 *
 * @param secret 以 Base64 编码的签名密钥
 * @param issuer 令牌签发者
 * @param audience 令牌受众
 * @param ttl 令牌有效期
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@ConfigurationProperties("jarvis.security.jwt")
record JwtProperties(String secret, String issuer, String audience, @DefaultValue("1h") Duration ttl) {

    JwtProperties {
        Assert.hasText(issuer, "必须配置 jarvis.security.jwt.issuer");
        Assert.hasText(audience, "必须配置 jarvis.security.jwt.audience");
        Assert.isTrue(ttl != null && ttl.getSeconds() >= 1, "jarvis.security.jwt.ttl 必须至少为 1 秒");
    }

    /**
     * 生成可用于日志的配置摘要，仅展示签发者、受众和有效期。
     *
     * @return JWT 配置摘要
     */
    @Override
    public String toString() {
        return "JwtProperties[issuer=" + issuer + ", audience=" + audience + ", ttl=" + ttl + "]";
    }
}
