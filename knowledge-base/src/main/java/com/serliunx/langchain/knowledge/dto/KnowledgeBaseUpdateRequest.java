package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * 表示修改指定知识库时在同一个 JSON 对象中提交的标识、名称和索引设置。
 *
 * @param knowledgeBaseId 待修改的知识库标识
 * @param enabled 对应用开放的开关，省略时保留当前值
 * @param settings 由请求中的名称和索引设置字段转换得到的设置
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库修改请求，省略的名称和索引设置保留当前值", allOf = KnowledgeBaseRequest.class)
public record KnowledgeBaseUpdateRequest(
        @Schema(description = "待修改的知识库标识", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
        String knowledgeBaseId,
        @Schema(description = "是否对已授权应用开放，省略时保留当前值") Boolean enabled,
        @JsonIgnore @Schema(hidden = true) KnowledgeBaseRequest settings) {

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static KnowledgeBaseUpdateRequest fromJson(@JsonProperty("knowledgeBaseId") String knowledgeBaseId,
                                               @JsonProperty("name") String name,
                                               @JsonProperty("enabled") JsonNode enabled,
                                               @JsonProperty("embeddingProvider") JsonNode embeddingProvider,
                                               @JsonProperty("embeddingModel") JsonNode embeddingModel,
                                               @JsonProperty("embeddingDimensions") JsonNode embeddingDimensions,
                                               @JsonProperty("chunkSizeCharacters") JsonNode chunkSizeCharacters,
                                               @JsonProperty("chunkOverlapCharacters") JsonNode chunkOverlapCharacters) {
        boolean hasEnabled = enabled != null && !enabled.isNull();
        if (hasEnabled && !enabled.isBoolean()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "开放状态须为布尔值");
        }
        return new KnowledgeBaseUpdateRequest(knowledgeBaseId, hasEnabled ? enabled.booleanValue() : null,
                KnowledgeBaseRequest.fromJson(name, embeddingProvider, embeddingModel, embeddingDimensions,
                        chunkSizeCharacters, chunkOverlapCharacters));
    }

    /**
     * 校验请求体中的知识库标识，并转换为 UUID。
     *
     * @return 待修改的知识库标识
     * @throws ApiException 知识库标识缺失或格式不正确时抛出
     */
    public UUID requireKnowledgeBaseId() {
        return KnowledgeRequestIds.requireKnowledgeBaseId(knowledgeBaseId);
    }
}
