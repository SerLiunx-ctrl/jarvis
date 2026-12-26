package com.serliunx.langchain.framework.common.web;

/**
 * 定义各服务共用的请求、鉴权及框架错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public enum CommonApiCode implements ApiCode {

    INVALID_REQUEST(1000),
    AUTHENTICATION_REQUIRED(1001),
    INVALID_ACCESS_TOKEN(1002),
    ACCESS_DENIED(1003),
    RESOURCE_NOT_FOUND(1004),
    METHOD_NOT_ALLOWED(1005),
    NOT_ACCEPTABLE(1006),
    CONFLICT(1007),
    CONTENT_TOO_LARGE(1008),
    UNSUPPORTED_MEDIA_TYPE(1009),
    RATE_LIMITED(1010),
    REQUEST_FAILED(1097),
    SERVICE_UNAVAILABLE(1098),
    INTERNAL_ERROR(1099);

    private final int code;

    CommonApiCode(int code) {
        this.code = code;
    }

    /**
     * 获取当前通用错误对应的业务码，用于填充响应中的 {@code code} 字段。
     *
     * @return 当前通用错误的整数编码
     */
    @Override
    public int code() {
        return code;
    }

    /**
     * 在框架错误未指定业务码时，按 HTTP 状态选择通用错误码。
     *
     * @param status HTTP 状态码
     * @return 对应的通用业务错误码
     */
    public static CommonApiCode forHttpStatus(int status) {
        return switch (status) {
            case 400 -> INVALID_REQUEST;
            case 401 -> AUTHENTICATION_REQUIRED;
            case 403 -> ACCESS_DENIED;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 409 -> CONFLICT;
            case 413 -> CONTENT_TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 429 -> RATE_LIMITED;
            case 503 -> SERVICE_UNAVAILABLE;
            default -> status >= 500 ? INTERNAL_ERROR : REQUEST_FAILED;
        };
    }
}
