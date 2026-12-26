package com.serliunx.langchain.framework.common.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.ConversionNotSupportedException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.util.StringUtils;
import org.springframework.web.ErrorResponse;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 将 Spring MVC 和业务接口的异常转换为带业务码的中文 JSON，并保留 HTTP 状态码与响应头。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class ChineseApiExceptionHandler implements HandlerExceptionResolver {

    private static final Locale ERROR_LOCALE = Locale.SIMPLIFIED_CHINESE;

    private final MessageSource messages;
    private final MessageSource defaultMessages;
    private final ObjectMapper mapper;

    ChineseApiExceptionHandler(MessageSource messages, ObjectMapper mapper) {
        this.messages = messages;
        this.mapper = mapper;
        var bundle = new ResourceBundleMessageSource();
        bundle.setBasename("jarvis-web-messages");
        bundle.setDefaultEncoding(UTF_8.name());
        bundle.setFallbackToSystemLocale(false);
        defaultMessages = bundle;
    }

    /**
     * 将可识别的 MVC 或业务异常写成统一的中文 JSON，保留异常提供的 HTTP 状态和响应头。
     *
     * @param request 发生异常的 HTTP 请求
     * @param response 待写入错误的 HTTP 响应
     * @param handler 处理当前请求的处理器，可能为 {@code null}
     * @param exception 要解析的异常
     * @return 响应写入后返回空的 {@link ModelAndView}，未处理时返回 {@code null}
     * @throws UncheckedIOException 写入错误响应失败时抛出
     */
    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response,
                                         Object handler, Exception exception) {
        if (response.isCommitted()) {
            return null;
        }

        int status;
        String message;
        switch (exception) {
            case ErrorResponse error -> {
                status = error.getStatusCode().value();
                message = messageFor(error, status);
                error.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
            }
            case HttpMessageNotReadableException ignored -> {
                status = HttpServletResponse.SC_BAD_REQUEST;
                message = messageFor(HttpMessageNotReadableException.class, null, status);
            }
            case HttpMessageNotWritableException ignored -> {
                status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
                message = messageFor(HttpMessageNotWritableException.class, null, status);
            }
            case ConversionNotSupportedException ignored -> {
                status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
                message = title(status);
            }
            case TypeMismatchException mismatch -> {
                status = HttpServletResponse.SC_BAD_REQUEST;
                message = messageFor(TypeMismatchException.class, new Object[]{mismatch.getPropertyName()}, status);
            }
            default -> {
                return null;
            }
        }

        ApiCode apiCode = exception instanceof ApiException businessException
                ? businessException.apiCode() : CommonApiCode.forHttpStatus(status);
        try {
            writeError(response, status, apiCode, message);
            return new ModelAndView();
        } catch (IOException exceptionWhileWriting) {
            throw new UncheckedIOException(exceptionWhileWriting);
        }
    }

    void writeError(HttpServletResponse response, int status, ApiCode apiCode, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ApiResult.error(apiCode, message));
    }

    private String messageFor(ErrorResponse error, int status) {
        String message = resolveMessage(error.getDetailMessageCode(),
                error.getDetailMessageArguments(messages, ERROR_LOCALE), null);
        if (StringUtils.hasText(message)) {
            return message;
        }
        if (error instanceof ResponseStatusException exception && (status < 500 || exception instanceof ApiException)
                && StringUtils.hasText(exception.getReason())) {
            return exception.getReason();
        }
        return title(status);
    }

    private String messageFor(Class<? extends Exception> type, Object[] arguments, int status) {
        return resolveMessage(ErrorResponse.getDefaultDetailMessageCode(type, null), arguments, title(status));
    }

    private String resolveMessage(String code, Object[] arguments, String fallback) {
        String message = messages.getMessage(code, arguments, null, ERROR_LOCALE);
        return StringUtils.hasText(message) ? message : defaultMessages.getMessage(code, arguments, fallback, ERROR_LOCALE);
    }

    static String title(int status) {
        return switch (status) {
            case 400 -> "请求无效";
            case 401 -> "认证失败";
            case 403 -> "访问被拒绝";
            case 404 -> "资源不存在";
            case 405 -> "请求方法不受支持";
            case 406 -> "响应格式不受支持";
            case 409 -> "请求冲突";
            case 413 -> "请求内容过大";
            case 415 -> "请求内容类型不受支持";
            case 429 -> "请求过于频繁";
            case 500 -> "服务器内部错误";
            case 503 -> "服务暂不可用";
            default -> status >= 500 ? "服务处理失败" : "请求处理失败";
        };
    }
}
