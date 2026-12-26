package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 定义账号认证接口的业务错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public enum AuthApiCode implements ApiCode {

    INVALID_USERNAME(2001),
    INVALID_PASSWORD(2002),
    USERNAME_ALREADY_EXISTS(2003),
    INVALID_CREDENTIALS(2004),
    ACCOUNT_NOT_FOUND(2005),
    ACCOUNT_DISABLED(2006);

    private final int code;

    AuthApiCode(int code) {
        this.code = code;
    }

    /**
     * 返回此账号认证错误对应的业务码。
     *
     * @return 写入接口响应的数字错误码
     */
    @Override
    public int code() {
        return code;
    }
}
