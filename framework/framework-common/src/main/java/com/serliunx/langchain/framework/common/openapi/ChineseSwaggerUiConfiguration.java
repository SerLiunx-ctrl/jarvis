package com.serliunx.langchain.framework.common.openapi;

import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.webmvc.ui.SwaggerIndexPageTransformer;
import org.springdoc.webmvc.ui.SwaggerIndexTransformer;
import org.springdoc.webmvc.ui.SwaggerWelcomeCommon;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.resource.TransformedResource;
import org.springframework.web.util.HtmlUtils;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 为 Swagger UI 入口声明简体中文，并加载本地的操作界面翻译脚本。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = {"springdoc.api-docs.enabled", "springdoc.swagger-ui.enabled"},
        havingValue = "true", matchIfMissing = true)
public class ChineseSwaggerUiConfiguration {

    @Bean
    SwaggerIndexTransformer chineseSwaggerIndexTransformer(SwaggerUiConfigProperties uiProperties,
                                                             SwaggerUiOAuthProperties oauthProperties,
                                                             SwaggerWelcomeCommon welcome,
                                                             ObjectMapperProvider mapperProvider) {
        var delegate = new SwaggerIndexPageTransformer(uiProperties, oauthProperties, welcome, mapperProvider);
        return (request, resource, chain) -> {
            var transformed = delegate.transform(request, resource, chain);
            if (!"index.html".equals(transformed.getFilename())) {
                return transformed;
            }

            String scriptUrl = HtmlUtils.htmlEscape(request.getContextPath() + "/swagger-ui-zh-cn.js");
            String title = StringUtils.hasText(uiProperties.getDocumentTitle())
                    ? uiProperties.getDocumentTitle() : "接口调试文档";
            String html = transformed.getContentAsString(UTF_8)
                    .replace("<html lang=\"en\">", "<html lang=\"zh-CN\">")
                    .replace("<title>Swagger UI</title>", "<title>" + HtmlUtils.htmlEscape(title) + "</title>")
                    .replace("</body>", "  <script src=\"" + scriptUrl + "\" defer></script>\n</body>");
            return new TransformedResource(transformed, html.getBytes(UTF_8));
        };
    }
}
