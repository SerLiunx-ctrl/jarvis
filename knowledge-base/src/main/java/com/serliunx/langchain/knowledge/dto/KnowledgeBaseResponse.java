package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexSettings;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 表示创建、查询或修改操作返回的知识库信息。
 *
 * @param id 知识库标识
 * @param name 知识库名称
 * @param enabled 是否允许已授权应用查询和检索该知识库
 * @param createdAt 知识库创建时间
 * @param updatedAt 知识库设置或文档引用最近一次变更时间
 * @param embeddingProvider 有效的向量模型服务类型
 * @param embeddingModel 有效的向量模型名称
 * @param embeddingDimensions 有效的向量维度
 * @param chunkSizeCharacters 有效的切片长度上限
 * @param chunkOverlapCharacters 有效的切片重叠长度
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库信息")
public record KnowledgeBaseResponse(
        @Schema(description = "知识库标识") UUID id,
        @Schema(description = "知识库名称") String name,
        @Schema(description = "是否对已授权应用开放") boolean enabled,
        @Schema(description = "知识库创建时间") OffsetDateTime createdAt,
        @Schema(description = "知识库最近修改时间") OffsetDateTime updatedAt,
        @Schema(description = "有效的向量模型服务类型") String embeddingProvider,
        @Schema(description = "有效的向量模型名称") String embeddingModel,
        @Schema(description = "有效的向量维度") int embeddingDimensions,
        @Schema(description = "有效的切片长度上限，按 Unicode 码点计数") int chunkSizeCharacters,
        @Schema(description = "有效的切片重叠长度，按 Unicode 码点计数") int chunkOverlapCharacters) {

    /**
     * 为文档上传和知识库检索提供当前有效的索引设置。
     *
     * @return 由当前响应字段组合的索引设置
     */
    @JsonIgnore
    public KnowledgeIndexSettings indexSettings() {
        return new KnowledgeIndexSettings(embeddingProvider, embeddingModel, embeddingDimensions,
                chunkSizeCharacters, chunkOverlapCharacters);
    }
}
