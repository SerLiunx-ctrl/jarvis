package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 按同一切片内的关键词共现组织轻量知识图谱及其来源证据。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "从已发布切片实时计算的关键词共现图，不推断实体间语义关系")
public record KnowledgeGraphResponse(
        @Schema(description = "本次分析的切片数") int scanned,
        @Schema(description = "是否存在未扫描的更多切片") boolean truncated,
        @Schema(description = "高频关键词和标题实体") List<Node> nodes,
        @Schema(description = "同切片共现关系") List<Edge> edges) {

    @Schema(description = "实体节点")
    public record Node(@Schema(description = "词条") String term,
                       @Schema(description = "涉及切片数") int count,
                       @Schema(description = "示例来源，最多三处") List<Evidence> sources) {
    }

    @Schema(description = "无向共现关系")
    public record Edge(@Schema(description = "词条一") String source,
                       @Schema(description = "词条二") String target,
                       @Schema(description = "同时出现的切片数") int count,
                       @Schema(description = "示例来源，最多三处") List<Evidence> sources) {
    }

    @Schema(description = "原文证据")
    public record Evidence(@Schema(description = "文档标识") UUID documentId,
                           @Schema(description = "文件名") String fileName,
                           @Schema(description = "切片标识") UUID chunkId,
                           @Schema(description = "切片序号") int chunkIndex,
                           @Schema(description = "标题路径") String headingPath,
                           @Schema(description = "正文摘录") String excerpt) {
    }
}
