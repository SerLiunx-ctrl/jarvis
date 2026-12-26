package com.serliunx.langchain.knowledge.config;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.service.ApplicationCallService;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import org.springframework.web.servlet.HandlerMapping;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * 只在开放接口的过滤链中校验应用请求头，并在请求上下文保存已认证的应用身份。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
final class ApplicationAuthenticationFilter extends OncePerRequestFilter {

    static final String APP_ID_HEADER = "X-App-Id";
    static final String APP_KEY_HEADER = "X-App-Key";
    static final String OPEN_API_AUTHORITY = "KNOWLEDGE_OPEN_API";
    private final ApplicationService applications;
    private final ApplicationCallService calls;
    private final ObjectMapper mapper;

    ApplicationAuthenticationFilter(ApplicationService applications, ApplicationCallService calls, ObjectMapper mapper) {
        this.calls = calls;
        this.applications = applications;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-API-Version", "v1");
        response.setHeader("Link", "</docs#versions>; rel=\"version-history\"");
        UUID appId = parseAppId(singleHeader(request, APP_ID_HEADER));
        String appKey = singleHeader(request, APP_KEY_HEADER);
        if (appId == null || appKey == null || appKey.isBlank()) {
            writeInvalidCredentials(response, mapper);
            return;
        }

        long started = System.nanoTime();
        ApplicationPrincipal application;
        try {
            application = applications.authenticate(appId, appKey, request.getRemoteAddr());
            response.setHeader("X-Request-Id", application.invocation().getRequestId().toString());
            application.invocation().getStages().add(new com.serliunx.langchain.knowledge.dto.ApplicationControls.Stage(
                    "应用认证", (System.nanoTime()-started)/1_000_000d));
        } catch (ApiException exception) {
            writeInvalidCredentials(response, mapper);
            return;
        } catch (DataAccessException exception) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getOutputStream(),
                    ApiResult.error(CommonApiCode.SERVICE_UNAVAILABLE, "应用认证服务暂不可用"));
            return;
        }

        int status = 500;
        try {
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(application, null,
                    List.of(new SimpleGrantedAuthority(OPEN_API_AUTHORITY))));
            SecurityContextHolder.setContext(context);
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            var pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            var operation = request.getMethod() + " " + (pattern == null ? "/api/open/**" : pattern);
            try {
                calls.record(application, operation, status, (System.nanoTime() - started) / 1_000_000);
            } catch (DataAccessException failure) {
                logger.warn("应用调用记录写入失败", failure);
            }
        }
    }

    static void writeInvalidCredentials(HttpServletResponse response, ObjectMapper mapper) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(),
                ApiResult.error(ApplicationApiCode.INVALID_CREDENTIALS, "应用凭据无效"));
    }

    private static String singleHeader(HttpServletRequest request, String name) {
        var values = request.getHeaders(name);
        if (!values.hasMoreElements()) {
            return null;
        }
        String value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }

    private static UUID parseAppId(String value) {
        if (value == null || value.length() != 36) {
            return null;
        }
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equalsIgnoreCase(value) ? id : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
