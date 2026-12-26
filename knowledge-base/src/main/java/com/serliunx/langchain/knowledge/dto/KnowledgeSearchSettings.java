package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 保存单库检索默认参数和默认筛选条件。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "单库检索配置，更新时空字段继承全局默认值")
public record KnowledgeSearchSettings(
        @Schema(description = "知识库标识") UUID knowledgeBaseId,
        @Schema(description = "单库检索策略") KnowledgeSearchStrategy strategy,
        @Schema(description = "默认文档筛选") KnowledgeSearchFilters filters) {
}
