package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import org.springframework.http.HttpStatus;

import java.util.UUID;

/**
 * 解析知识库 JSON 请求中的必填资源标识，并统一返回中文校验错误。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
final class KnowledgeRequestIds {

    private KnowledgeRequestIds() {
    }

    static UUID requireKnowledgeBaseId(String value) {
        return requireId(value, "知识库标识");
    }

    static UUID requireId(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, label + "不能为空");
        }
        String text = value.strip();
        try {
            UUID id = UUID.fromString(text);
            if (id.toString().equalsIgnoreCase(text)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // 无效字符串统一使用业务参数错误。
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, label + "格式无效");
    }
}
