package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 定义知识库名称校验和资源查询的业务错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public enum KnowledgeBaseApiCode implements ApiCode {

    INVALID_NAME(3001),
    KNOWLEDGE_BASE_NOT_FOUND(3002);

    private final int code;

    KnowledgeBaseApiCode(int code) {
        this.code = code;
    }

    /**
     * 获取当前知识库错误在统一响应中使用的业务码。
     *
     * @return 知识库错误的整数编码
     */
    @Override
    public int code() {
        return code;
    }
}
