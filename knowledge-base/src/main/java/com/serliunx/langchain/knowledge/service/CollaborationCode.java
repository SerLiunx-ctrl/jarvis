package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;
import com.serliunx.langchain.framework.common.web.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 定义协作授权与受控访问接口的错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public enum CollaborationCode implements ApiCode {
    INVALID(8501,HttpStatus.BAD_REQUEST),
    MISSING(8502,HttpStatus.NOT_FOUND),
    DENIED(8503,HttpStatus.FORBIDDEN),
    CONFLICT(8504,HttpStatus.CONFLICT),
    LINK_INVALID(8505,HttpStatus.GONE),
    LINK_PASSWORD(8506,HttpStatus.UNAUTHORIZED),
    THROTTLED(8507,HttpStatus.TOO_MANY_REQUESTS);

    private final int value;
    private final HttpStatus status;

    CollaborationCode(int value, HttpStatus status) {
        this.value = value;
        this.status = status;
    }

    /** 返回协作业务码。 */
    @Override
    public int code() {
        return value;
    }

    /** 创建可向调用者展示的中文错误。 */
    public ApiException error(String message) {
        return new ApiException(status, this, message);
    }
}
