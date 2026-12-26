package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 表示文件在一个知识库中的引用及其独立索引状态。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "文件的知识库引用")
public record KnowledgeFileReference(
        @Schema(description = "引用文件的知识库标识") UUID knowledgeBaseId,
        @Schema(description = "知识库名称") String name,
        @Schema(description = "该知识库内的文档标识") UUID documentId,
        @Schema(description = "该文档的索引状态") String status) {
}
