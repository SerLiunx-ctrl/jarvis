package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;
import com.serliunx.langchain.framework.common.web.ApiException;
import org.springframework.http.HttpStatus;

/**
 * 定义模型目录、调用和配置相关错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public enum ModelApiCode implements ApiCode {
    INVALID(8401,HttpStatus.BAD_REQUEST),
    MISSING(8402,HttpStatus.NOT_FOUND),
    CONFLICT(8403,HttpStatus.CONFLICT),
    UNAVAILABLE(8404,HttpStatus.SERVICE_UNAVAILABLE),
    CAPACITY(8405,HttpStatus.TOO_MANY_REQUESTS);

    private final int code;
    private final HttpStatus status;

    ModelApiCode(int code,HttpStatus status) {
        this.code=code;
        this.status=status;
    }

    /** 返回接口业务码。 */
    @Override
    public int code() {
        return code;
    }

    /** 生成带中文提示的接口异常。 */
    public ApiException error(String message) {
        return new ApiException(status,this,message);
    }
}
