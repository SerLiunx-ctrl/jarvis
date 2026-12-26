package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 返回指定知识库经过融合、重排和去重的检索结果。
 *
 * @param records 命中的切片，知识库没有就绪索引时为空列表
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库检索结果")
public record KnowledgeSearchResponse(
        @Schema(description = "重排去重后的命中切片，完整标题命中优先") List<KnowledgeSearchMatch> records) {
}
