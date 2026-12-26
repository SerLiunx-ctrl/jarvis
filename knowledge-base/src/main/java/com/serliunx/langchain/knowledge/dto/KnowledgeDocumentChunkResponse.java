package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 表示文档切片分页查询返回的切片正文和来源信息。
 *
 * @param id 切片标识
 * @param documentId 所属文档标识
 * @param chunkIndex 切片在文档中的顺序编号，从 0 开始
 * @param content 切片正文
 * @param headingPath 标题路径，Excel 切片取工作表名称
 * @param createdAt 切片创建时间
 * @param pageNumber PDF 原文页码，从 1 开始
 * @param sheetName Excel 工作表名称
 * @param cellRange Excel 单元格范围
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库文档切片")
public record KnowledgeDocumentChunkResponse(
        @Schema(description = "切片标识") UUID id,
        @Schema(description = "所属文档标识") UUID documentId,
        @Schema(description = "切片在文档中的顺序编号，从 0 开始") int chunkIndex,
        @Schema(description = "切片正文") String content,
        @Schema(description = "标题路径，Excel 切片取工作表名称，无标题时为空") String headingPath,
        @Schema(description = "切片创建时间") OffsetDateTime createdAt,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "PDF 原文页码，从 1 开始", example = "12") Integer pageNumber,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Excel 工作表名称", example = "设备清单") String sheetName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Excel 单元格范围，使用 A1 表示法", example = "A18:F20") String cellRange) {
}
