package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 定义账号文件不存在和仍被知识库引用的业务码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public enum KnowledgeFileApiCode implements ApiCode {

    FILE_NOT_FOUND(6001),
    FILE_REFERENCED(6002);

    private final int code;

    KnowledgeFileApiCode(int code) {
        this.code = code;
    }

    /**
     * 返回统一响应中的文件业务码。
     *
     * @return 当前业务错误的整数编码
     */
    @Override
    public int code() {
        return code;
    }
}
