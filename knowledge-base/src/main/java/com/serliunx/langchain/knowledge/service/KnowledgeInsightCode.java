package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 定义结构化查询参数错误与人工去重冲突对应的业务错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public enum KnowledgeInsightCode implements ApiCode {
    INVALID_TABLE(8601),
    STALE_EVIDENCE(8602),
    INVALID_ANALYSIS(8603);

    private final int code;

    KnowledgeInsightCode(int code) {
        this.code = code;
    }

    /** 返回结构化分析业务错误编号。 */
    @Override
    public int code() {
        return code;
    }
}
