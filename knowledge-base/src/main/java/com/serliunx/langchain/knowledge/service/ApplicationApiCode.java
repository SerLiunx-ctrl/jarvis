package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 定义应用管理和应用密钥认证的业务错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public enum ApplicationApiCode implements ApiCode {

    INVALID_APPLICATION(5000),
    APPLICATION_NOT_FOUND(5001),
    INVALID_CREDENTIALS(5002);

    private final int code;

    ApplicationApiCode(int code) {
        this.code = code;
    }

    /**
     * 返回统一响应中使用的业务错误码。
     *
     * @return 当前错误的编码
     */
    @Override
    public int code() {
        return code;
    }
}
