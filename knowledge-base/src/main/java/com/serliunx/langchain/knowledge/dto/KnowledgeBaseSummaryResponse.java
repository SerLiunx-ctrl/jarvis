package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 提供平台知识库卡片所需的知识库信息、文档数量与应用授权。
 *
 * @param knowledgeBase 知识库基础信息，展开在同一级响应中
 * @param documentCount 当前引用的文档数量
 * @param applications 已绑定该库的应用
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "平台知识库列表项及应用授权")
public record KnowledgeBaseSummaryResponse(
        @JsonUnwrapped KnowledgeBaseResponse knowledgeBase,
        @Schema(description = "当前引用的文档数量") long documentCount,
        @Schema(description = "与该库绑定的应用，包含暂时停用的应用") List<ApplicationReference> applications) {

    /**
     * 提供应用管理的跳转标识和展示名称。
     *
     * @param appId 应用标识
     * @param name 应用名称
     * @param enabled 应用是否启用
     */
    public record ApplicationReference(
            @Schema(description = "应用标识") UUID appId,
            @Schema(description = "应用名称") String name,
            @Schema(description = "应用是否启用") boolean enabled) {
    }
}
