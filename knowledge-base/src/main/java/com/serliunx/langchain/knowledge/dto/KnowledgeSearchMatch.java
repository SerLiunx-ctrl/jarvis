package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 表示知识库检索命中的切片及其来源文档。
 *
 * @param chunkId 切片标识
 * @param content 切片正文
 * @param similarity 问题与切片的余弦相似度
 * @param chunkIndex 切片在文档内的序号
 * @param headingPath 切片所属的标题路径，Excel 切片取工作表名称
 * @param documentId 来源文档标识
 * @param fileName 来源文档文件名
 * @param knowledgeBaseId 来源知识库标识
 * @param knowledgeBaseName 来源知识库名称
 * @param pageNumber PDF 原文页码，从 1 开始
 * @param sheetName Excel 工作表名称
 * @param cellRange Excel 单元格范围
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "检索命中的文档切片")
public record KnowledgeSearchMatch(
        @Schema(description = "切片标识") UUID chunkId,
        @Schema(description = "切片正文") String content,
        @Schema(description = "问题向量与切片向量的余弦相似度，返回顺序由综合相关性决定",
                minimum = "-1", maximum = "1", example = "0.86")
        double similarity,
        @Schema(description = "切片在文档内的序号，从 0 开始") int chunkIndex,
        @Schema(description = "切片所属的标题路径，Excel 切片取工作表名称") String headingPath,
        @Schema(description = "来源文档标识") UUID documentId,
        @Schema(description = "来源文档文件名") String fileName,
        @Schema(description = "来源知识库标识") UUID knowledgeBaseId,
        @Schema(description = "来源知识库名称") String knowledgeBaseName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "PDF 原文页码，从 1 开始", example = "12") Integer pageNumber,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Excel 工作表名称", example = "设备清单") String sheetName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Excel 单元格范围，使用 A1 表示法", example = "A18:F20") String cellRange) {
}
