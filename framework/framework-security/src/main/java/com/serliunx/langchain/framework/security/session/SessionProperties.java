package com.serliunx.langchain.framework.security.session;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

/**
 * 配置 Redis 会话的有效期和键命名空间。
 *
 * @param ttl 会话有效期，按整秒计算
 * @param keyPrefix 用于隔离会话的 Redis 键前缀，按配置原样使用
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@ConfigurationProperties("jarvis.security.session")
record SessionProperties(@DefaultValue("1h") Duration ttl,
                         @DefaultValue("jarvis:security:session:") String keyPrefix) {

    SessionProperties {
        Assert.isTrue(ttl != null && ttl.getSeconds() >= 1, "jarvis.security.session.ttl 必须至少为 1 秒");
        Assert.hasText(keyPrefix, "jarvis.security.session.key-prefix 不能为空");
    }
}
