package com.serliunx.langchain.knowledge.config;

import com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import jakarta.servlet.DispatcherType;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 为开放接口配置独立的应用认证链，并生成平台与开放接口的 OpenAPI 分组。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Configuration(proxyBeanMethods = false)
class KnowledgeOpenApiConfiguration {

    private static final String OPEN_PATHS = "/api/open/**";
    private static final String APP_ID_SCHEME = "appId";
    private static final String APP_KEY_SCHEME = "appKey";

    @Bean
    @Order(1)
    SecurityFilterChain applicationSecurityFilterChain(HttpSecurity http, ObjectMapper mapper,
                                                       ApplicationService applications) throws Exception {
        return http
                .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(OPEN_PATHS))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .addFilterBefore(new ApplicationAuthenticationFilter(applications, mapper),
                        AnonymousAuthenticationFilter.class)
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) ->
                        ApplicationAuthenticationFilter.writeInvalidCredentials(response, mapper)))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .anyRequest().hasAuthority(ApplicationAuthenticationFilter.OPEN_API_AUTHORITY))
                .build();
    }

    @Bean
    GroupedOpenApi publicKnowledgeApiDocumentation() {
        return GroupedOpenApi.builder().group("open-api").displayName("知识库开放接口")
                .pathsToMatch(OPEN_PATHS).build();
    }

    @Bean
    GroupedOpenApi platformKnowledgeApiDocumentation() {
        return GroupedOpenApi.builder().group("platform").displayName("知识库平台管理")
                .pathsToMatch("/api/**").pathsToExclude(OPEN_PATHS).build();
    }

    @Bean
    GlobalOpenApiCustomizer describeApplicationAuthentication() {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            var paths = openApi.getPaths();
            boolean hasOpenPaths = paths.keySet().stream().anyMatch(path -> path.startsWith("/api/open/"));
            if (!hasOpenPaths) {
                return;
            }
            openApi.getComponents()
                    .addSecuritySchemes(APP_ID_SCHEME, apiKeyHeader(ApplicationAuthenticationFilter.APP_ID_HEADER,
                            "应用管理中显示的 AppID。"))
                    .addSecuritySchemes(APP_KEY_SCHEME, apiKeyHeader(ApplicationAuthenticationFilter.APP_KEY_HEADER,
                            "应用创建或轮换密钥时返回的 AppKey，须与 AppID 一起通过 HTTPS 请求头发送。"));
            paths.forEach((path, item) -> {
                if (path.startsWith("/api/open/")) {
                    item.readOperations().forEach(operation -> operation.setSecurity(List.of(
                            new SecurityRequirement().addList(APP_ID_SCHEME).addList(APP_KEY_SCHEME))));
                }
            });
            if (paths.keySet().stream().allMatch(path -> path.startsWith("/api/open/"))) {
                openApi.getComponents().getSecuritySchemes().remove(OpenApiConfiguration.BEARER_AUTH);
                openApi.getInfo().title("Jarvis 知识库开放接口").description(
                        "同时使用 X-App-Id 和 X-App-Key 请求头认证应用。应用可创建知识库，"
                                + "管理已授权且已对外开放的知识库和文档，并查询文档切片或执行检索。"
                                + "应用授权及知识库对外开放状态由平台账号管理。");
            }
        };
    }

    private static SecurityScheme apiKeyHeader(String header, String description) {
        return new SecurityScheme().type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.HEADER)
                .name(header).description(description);
    }
}
