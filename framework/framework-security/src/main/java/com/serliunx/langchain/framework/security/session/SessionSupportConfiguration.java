package com.serliunx.langchain.framework.security.session;

import com.serliunx.langchain.framework.security.PasswordEncodingConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 供应用显式导入，注册 Redis 会话服务及共用密码编码器。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@EnableConfigurationProperties(SessionProperties.class)
@Import(PasswordEncodingConfiguration.class)
public class SessionSupportConfiguration {

    @Bean
    SessionService sessionService(StringRedisTemplate redis, SessionProperties properties) {
        return new SessionService(redis, properties);
    }
}
