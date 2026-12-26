package com.serliunx.langchain.knowledge.web;

import com.serliunx.langchain.framework.common.web.ApiCode;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * 表示同时携带 HTTP 状态和业务错误码的知识库接口异常。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class KnowledgeApiException extends ApiException {

    /**
     * 创建包含 HTTP 状态、业务错误码和错误提示的接口异常。
     *
     * @param status 响应的 HTTP 状态
     * @param apiCode 标识失败原因的业务错误码
     * @param message 面向调用方的错误提示
     */
    public KnowledgeApiException(HttpStatusCode status, ApiCode apiCode, String message) {
        super(status, apiCode, message);
    }

    /** 将知识库不存在和不属于当前账号统一处理为同一资源不存在错误。 */
    public static KnowledgeApiException missingLibrary() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
    }
}
