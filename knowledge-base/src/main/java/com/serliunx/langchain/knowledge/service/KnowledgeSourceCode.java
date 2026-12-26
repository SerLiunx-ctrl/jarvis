package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 标识数据源不存在和重复提交的业务错误。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public enum KnowledgeSourceCode implements ApiCode {
    NOT_FOUND(8201), ALREADY_EXISTS(8202), BUSY(8203);

    private final int value;

    KnowledgeSourceCode(int value) {
        this.value = value;
    }

    /** 返回数据源错误对应的整数编码。 */
    @Override
    public int code() {
        return value;
    }
}
