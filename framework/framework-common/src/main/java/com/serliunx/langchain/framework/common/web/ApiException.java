package com.serliunx.langchain.framework.common.web;

import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;

/**
 * 表示携带 HTTP 状态、独立业务码和可公开提示的接口异常。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public class ApiException extends ResponseStatusException {

    private final ApiCode apiCode;

    /**
     * 创建包含 HTTP 状态、业务码和公开提示的异常。
     *
     * @param status 响应的 HTTP 状态
     * @param apiCode 接口业务码
     * @param message 可直接返回给调用方的提示
     */
    public ApiException(HttpStatusCode status, ApiCode apiCode, String message) {
        this(status, apiCode, message, null);
    }

    /**
     * 创建包含公开提示及内部异常原因的接口异常。
     *
     * @param status 响应的 HTTP 状态
     * @param apiCode 接口业务码
     * @param message 可直接返回给调用方的提示
     * @param cause 用于服务端诊断的原始异常
     */
    public ApiException(HttpStatusCode status, ApiCode apiCode, String message, Throwable cause) {
        super(status, message, cause);
        this.apiCode = apiCode;
    }

    /**
     * 获取接口失败对应的业务码。
     *
     * @return 响应中的业务码
     */
    public ApiCode apiCode() {
        return apiCode;
    }
}
