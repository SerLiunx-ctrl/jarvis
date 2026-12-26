package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * 表示创建或修改知识库时提交的名称和索引设置。
 *
 * @param name 知识库名称，创建时必填，修改时可省略
 * @param embeddingProvider 向量模型服务类型
 * @param embeddingModel 向量模型名称
 * @param embeddingDimensions 向量维度
 * @param chunkSizeCharacters 每个切片最多包含的 Unicode 码点数
 * @param chunkOverlapCharacters 相邻切片的重叠码点数
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库名称及索引设置，省略的配置项在创建时使用系统默认值，在修改时保留当前值")
public record KnowledgeBaseRequest(
        @Schema(description = "知识库名称，创建时必填，去除首尾空白后须包含 1 至 100 个 Unicode 码点") String name,
        @Schema(description = "向量模型服务类型", allowableValues = {"ollama", "openai-compatible"}) String embeddingProvider,
        @Schema(description = "向量模型名称") String embeddingModel,
        @Schema(description = "向量维度", minimum = "1", maximum = "16000") Integer embeddingDimensions,
        @Schema(description = "切片长度上限，按 Unicode 码点计数", minimum = "1") Integer chunkSizeCharacters,
        @Schema(description = "切片重叠长度，按 Unicode 码点计数，须小于切片长度上限", minimum = "0") Integer chunkOverlapCharacters) {

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static KnowledgeBaseRequest fromJson(@JsonProperty("name") String name,
                                         @JsonProperty("embeddingProvider") JsonNode embeddingProvider,
                                         @JsonProperty("embeddingModel") JsonNode embeddingModel,
                                         @JsonProperty("embeddingDimensions") JsonNode embeddingDimensions,
                                         @JsonProperty("chunkSizeCharacters") JsonNode chunkSizeCharacters,
                                         @JsonProperty("chunkOverlapCharacters") JsonNode chunkOverlapCharacters) {
        return new KnowledgeBaseRequest(name, optionalText(embeddingProvider, "向量模型服务类型"),
                optionalText(embeddingModel, "向量模型名称"),
                optionalInteger(embeddingDimensions, "向量维度"),
                optionalInteger(chunkSizeCharacters, "切片长度"),
                optionalInteger(chunkOverlapCharacters, "切片重叠长度"));
    }

    private static String optionalText(JsonNode value, String label) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, label + "须为字符串");
        }
        return value.asString();
    }

    private static Integer optionalInteger(JsonNode value, String label) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, label + "须为整数");
        }
        return value.intValue();
    }
}
