package com.serliunx.langchain.framework.common.openapi;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 为各服务提供共享的 OpenAPI 配置，定义文档元信息与 HTTP Bearer 认证说明。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    public static final String BEARER_AUTH = "bearerAuth";

    @Bean
    OpenAPI jarvisOpenApi(@Value("${jarvis.openapi.title:${spring.application.name:Jarvis} 接口文档}") String title,
                         @Value("${jarvis.openapi.description:}") String description) {
        return new OpenAPI()
                .info(new Info().title(title).version("v1").description(description.isBlank() ? null : description))
                .components(new Components().addSecuritySchemes(BEARER_AUTH,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .description("在 Authorization 请求头中使用 Bearer 访问令牌。")));
    }

    @Bean
    OpenApiCustomizer localizeGeneratedServers() {
        return openApi -> {
            if (openApi.getServers() != null) {
                for (var server : openApi.getServers()) {
                    if ("Generated server url".equals(server.getDescription())) {
                        server.setDescription("当前服务地址");
                    }
                }
            }
        };
    }
}
