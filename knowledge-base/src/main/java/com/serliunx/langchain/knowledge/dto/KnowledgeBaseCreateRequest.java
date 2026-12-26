package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 表示平台账号创建知识库并引用已有原文件的请求。
 *
 * @param settings 名称及索引设置
 * @param fileIds 需要引用并建立索引的文件标识
 * @param processing 可选模板快照，先保存再引用文件
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "创建知识库，可同时引用已上传的文件", allOf = KnowledgeBaseRequest.class, requiredProperties = "name")
public record KnowledgeBaseCreateRequest(
        @JsonIgnore @Schema(hidden = true) KnowledgeBaseRequest settings,
        @Schema(description = "当前账号已上传的文件标识列表，可省略") List<UUID> fileIds,
        @Schema(description = "可选的解析规则模板，显式索引设置优先") Processing.Rules processing) {

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static KnowledgeBaseCreateRequest fromJson(@JsonProperty("name") String name,
                                               @JsonProperty("embeddingProvider") JsonNode provider,
                                               @JsonProperty("embeddingModel") JsonNode model,
                                               @JsonProperty("embeddingDimensions") JsonNode dimensions,
                                               @JsonProperty("chunkSizeCharacters") JsonNode chunkSize,
                                               @JsonProperty("chunkOverlapCharacters") JsonNode overlap,
                                               @JsonProperty("fileIds") JsonNode fileIds,
                                               @JsonProperty("processing") Processing.Rules processing) {
        var settings = KnowledgeBaseRequest.fromJson(name, provider, model, dimensions, chunkSize, overlap);
        if (fileIds == null || fileIds.isNull()) {
            return new KnowledgeBaseCreateRequest(settings, List.of(),processing);
        }
        if (!fileIds.isArray()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "文件标识列表须为数组");
        }
        var ids = new TreeSet<UUID>();
        for (JsonNode id : fileIds) {
            ids.add(KnowledgeRequestIds.requireId(id.isString() ? id.asString() : null, "文件标识"));
        }
        return new KnowledgeBaseCreateRequest(settings, List.copyOf(ids),processing);
    }
}
