package com.serliunx.langchain.framework.security.web;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.security.session.SessionStoreUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.BearerTokenError;
import org.springframework.security.oauth2.server.resource.BearerTokenErrorCodes;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * 在保留 Bearer 认证标准响应头和状态码的同时，为认证及授权失败写入统一的中文响应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class ChineseBearerErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final BearerTokenAuthenticationEntryPoint authenticationEntryPoint = new BearerTokenAuthenticationEntryPoint();
    private final BearerTokenAccessDeniedHandler accessDeniedHandler = new BearerTokenAccessDeniedHandler();
    private final ObjectMapper objectMapper;

    /**
     * 创建用于写入 Bearer 认证和授权错误响应的处理器。
     *
     * @param objectMapper 用于序列化统一错误响应的 Jackson 对象映射器
     */
    public ChineseBearerErrorHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 将会话服务故障返回为 HTTP 503，为其他 Bearer 认证失败设置标准响应头并写入中文 JSON。
     *
     * @param request 认证失败的 HTTP 请求
     * @param response 待写入认证错误的 HTTP 响应
     * @param failure 认证失败的原因
     * @throws IOException 写入响应失败时抛出
     */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException failure)
            throws IOException {
        if (failure instanceof AuthenticationServiceException) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            writeError(response, CommonApiCode.SERVICE_UNAVAILABLE, SessionStoreUnavailableException.MESSAGE);
            return;
        }

        CommonApiCode code = CommonApiCode.AUTHENTICATION_REQUIRED;
        String detail = "请提供 Bearer 访问令牌";
        AuthenticationException challenge = failure;
        if (failure instanceof OAuth2AuthenticationException oauthFailure) {
            OAuth2Error error = oauthFailure.getError();
            boolean invalidRequest = BearerTokenErrorCodes.INVALID_REQUEST.equals(error.getErrorCode());
            code = invalidRequest ? CommonApiCode.INVALID_REQUEST : CommonApiCode.INVALID_ACCESS_TOKEN;
            detail = invalidRequest ? "Bearer 访问令牌的请求格式不正确" : "访问令牌无效或已过期";
            // 认证响应头保留标准错误码，具体提示通过 JSON 正文返回。
            OAuth2Error publicError = error instanceof BearerTokenError bearerError
                    ? new BearerTokenError(error.getErrorCode(), bearerError.getHttpStatus(), null,
                            error.getUri(), bearerError.getScope())
                    : new OAuth2Error(error.getErrorCode(), null, error.getUri());
            challenge = new OAuth2AuthenticationException(publicError);
        }

        authenticationEntryPoint.commence(request, response, challenge);
        writeError(response, code, detail);
    }

    /**
     * 处理访问权限不足，设置 Bearer 授权失败的标准状态和响应头，并写入中文 JSON。
     *
     * @param request 被拒绝的 HTTP 请求
     * @param response 待写入权限错误的 HTTP 响应
     * @param failure 访问被拒绝的原因
     * @throws IOException 写入响应失败时抛出
     */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException failure)
            throws IOException {
        accessDeniedHandler.handle(request, response, failure);
        writeError(response, CommonApiCode.ACCESS_DENIED, "当前账号没有访问权限");
    }

    private void writeError(HttpServletResponse response, CommonApiCode code, String message) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ApiResult.error(code, message));
    }
}
