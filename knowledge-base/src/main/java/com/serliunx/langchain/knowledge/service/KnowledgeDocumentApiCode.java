package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;

/**
 * 定义知识库文档上传、访问及索引管理的业务错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public enum KnowledgeDocumentApiCode implements ApiCode {

    INVALID_FILE(4001),
    UNSUPPORTED_FORMAT(4002),
    DOCUMENT_NOT_FOUND(4003),
    FILE_ALREADY_LINKED(4004),
    INDEX_ALREADY_QUEUED(4005);

    private final int code;

    KnowledgeDocumentApiCode(int code) {
        this.code = code;
    }

    /**
     * 获取当前文档错误在统一响应中使用的业务码。
     *
     * @return 文档错误的整数编码
     */
    @Override
    public int code() {
        return code;
    }
}
