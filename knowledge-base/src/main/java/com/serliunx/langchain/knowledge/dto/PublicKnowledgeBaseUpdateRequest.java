package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * 接收应用修改知识库时提交的标识、名称和索引设置。
 *
 * @param knowledgeBaseId 待修改的知识库标识
 * @param settings 应用提交的知识库名称与索引设置
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "应用修改知识库的请求，省略的名称和索引设置保留当前值", allOf = KnowledgeBaseRequest.class)
public record PublicKnowledgeBaseUpdateRequest(
        @Schema(description = "待修改的知识库标识", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
        String knowledgeBaseId,
        @JsonIgnore @Schema(hidden = true) KnowledgeBaseRequest settings) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static PublicKnowledgeBaseUpdateRequest fromJson(JsonNode body) {
        var settings = PublicKnowledgeBaseCreateRequest.readSettings(body);
        return new PublicKnowledgeBaseUpdateRequest(
                PublicKnowledgeBaseCreateRequest.readText(body.get("knowledgeBaseId"), "知识库标识"), settings);
    }

    /**
     * 将请求中的知识库标识转换为 UUID。
     *
     * @return 有效的目标知识库标识
     * @throws com.serliunx.langchain.framework.common.web.ApiException 标识缺失或格式无效时抛出
     */
    public UUID requireKnowledgeBaseId() {
        return KnowledgeRequestIds.requireKnowledgeBaseId(knowledgeBaseId);
    }
}
