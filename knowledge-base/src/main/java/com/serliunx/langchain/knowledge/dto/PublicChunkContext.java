package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 提供命中切片及其在同一文档内的相邻正文。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "原文上下文，包含中心切片")
public record PublicChunkContext(
        @Schema(description = "目标知识库") UUID knowledgeBaseId,
        @Schema(description = "目标文档") UUID documentId,
        @Schema(description = "中心切片标识") UUID chunkId,
        @Schema(description = "按原文顺序排列的切片，已跳过禁用片段") List<KnowledgeDocumentChunkResponse> chunks) {
}
