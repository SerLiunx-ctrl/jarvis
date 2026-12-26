package com.serliunx.langchain.knowledge.config;

import com.serliunx.langchain.framework.common.openapi.ChineseSwaggerUiConfiguration;
import com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration;
import com.serliunx.langchain.framework.common.web.ChineseWebErrorConfiguration;
import com.serliunx.langchain.framework.security.session.SessionService;
import com.serliunx.langchain.framework.security.session.SessionSupportConfiguration;
import com.serliunx.langchain.framework.security.web.ChineseBearerErrorHandler;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import tools.jackson.databind.ObjectMapper;

/**
 * 配置知识库服务的 HTTP 鉴权，开放注册、登录和接口文档，并使用 Redis 会话认证 Bearer 令牌。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Configuration(proxyBeanMethods = false)
@Import({SessionSupportConfiguration.class, ChineseWebErrorConfiguration.class,
        OpenApiConfiguration.class, ChineseSwaggerUiConfiguration.class})
class KnowledgeWebConfiguration {

    @Bean
    SecurityFilterChain knowledgeSecurityFilterChain(HttpSecurity http, ObjectMapper objectMapper,
                                                     SessionService sessionService) throws Exception {
        var bearerErrors = new ChineseBearerErrorHandler(objectMapper);
        var paths = PathPatternRequestMatcher.withDefaults();
        var loginAndRegistration = new OrRequestMatcher(paths.matcher(HttpMethod.POST, "/api/auth/login"),
                paths.matcher(HttpMethod.POST, "/api/auth/register"));
        var bearerTokens = new BearerTokenAuthenticationConverter();
        return http
                // 从 Authorization 请求头验证令牌，Servlet 会话不保存认证上下文。
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(loginAndRegistration).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/public/libraries").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/public/library-content").permitAll()
                        .requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                "/swagger-ui-zh-cn.js", "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(bearerErrors)
                        .accessDeniedHandler(bearerErrors)
                        // 调试工具可能自动给登录请求带上过期令牌，登录仍以提交的账号凭据为准。
                        .authenticationConverter(request -> loginAndRegistration.matches(request)
                                ? null : bearerTokens.convert(request))
                        .opaqueToken(opaque -> opaque.introspector(sessionService))
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            /**
                             * 将 Bearer 校验失败交给统一错误处理器，包括会话存储故障。
                             *
                             * @param filter 待配置的 Bearer 认证过滤器
                             * @param <T> 过滤器的具体类型
                             * @return 已配置错误处理的过滤器
                             */
                            @Override
                            public <T extends BearerTokenAuthenticationFilter> T postProcess(T filter) {
                                filter.setAuthenticationFailureHandler(bearerErrors::commence);
                                return filter;
                            }
                        }))
                .build();
    }
}
