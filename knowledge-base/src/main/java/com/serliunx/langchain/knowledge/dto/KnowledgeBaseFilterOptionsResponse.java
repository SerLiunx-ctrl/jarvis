package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.knowledge.dto.KnowledgeBaseSummaryResponse.ApplicationReference;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 提供当前账号知识库列表使用的模型与绑定应用筛选选项。
 *
 * @param embeddingModels 知识库当前使用的向量模型名称
 * @param applications 已绑定至少一个知识库的账号应用
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "当前账号的知识库筛选选项")
public record KnowledgeBaseFilterOptionsResponse(
        @Schema(description = "知识库当前使用的向量模型") List<String> embeddingModels,
        @Schema(description = "已绑定知识库的应用，包含已停用的应用") List<ApplicationReference> applications) {
}
