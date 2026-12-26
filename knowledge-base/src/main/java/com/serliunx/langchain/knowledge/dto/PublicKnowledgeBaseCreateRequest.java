package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * 接收应用创建知识库时提交的名称和索引设置。
 *
 * @param settings 应用提交的知识库名称与索引设置
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "应用创建知识库的请求，由系统提供省略的索引设置",
        allOf = KnowledgeBaseRequest.class, requiredProperties = {"name"})
public record PublicKnowledgeBaseCreateRequest(@JsonIgnore @Schema(hidden = true) KnowledgeBaseRequest settings) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static PublicKnowledgeBaseCreateRequest fromJson(JsonNode body) {
        return new PublicKnowledgeBaseCreateRequest(readSettings(body));
    }

    static KnowledgeBaseRequest readSettings(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalidRequest("知识库请求须为 JSON 对象");
        }
        if (body.has("enabled")) {
            throw invalidRequest("知识库对外开放状态由平台账号管理");
        }
        return KnowledgeBaseRequest.fromJson(readText(body.get("name"), "知识库名称"), body.get("embeddingProvider"),
                body.get("embeddingModel"), body.get("embeddingDimensions"), body.get("chunkSizeCharacters"),
                body.get("chunkOverlapCharacters"));
    }

    static String readText(JsonNode value, String label) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalidRequest(label + "须为字符串");
        }
        return value.asString();
    }

    private static ApiException invalidRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }
}
