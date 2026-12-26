package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;
import com.serliunx.langchain.framework.common.web.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 定义授权管理和资源并发控制的业务错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public enum AdministrationCode implements ApiCode {
    DENIED(8001, HttpStatus.FORBIDDEN),
    CONFLICT(8002, HttpStatus.CONFLICT),
    INVALID(8003, HttpStatus.BAD_REQUEST),
    MISSING(8004, HttpStatus.NOT_FOUND),
    BUSY(8301, HttpStatus.TOO_MANY_REQUESTS),
    UNAVAILABLE(8302, HttpStatus.SERVICE_UNAVAILABLE);

    private final int code;
    private final HttpStatus status;

    AdministrationCode(int code, HttpStatus status) {
        this.code = code;
        this.status = status;
    }

    /** 获取响应业务码。 */
    @Override
    public int code() {
        return code;
    }

    /** 根据当前错误生成中文接口异常。 */
    public ApiException error(String message) {
        return new ApiException(status, this, message);
    }
}
