package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.framework.common.web.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 返回原始行号、列坐标、按条件筛选的显示值以及跨页统计。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "Excel 工作表预览与检索结果")
public record SpreadsheetResult(
        @Schema(description = "工作表名称列表") List<String> sheets,
        @Schema(description = "当前工作表名称") String sheetName,
        @Schema(description = "可选列字母与首行文本提示") Map<String, String> availableColumns,
        @Schema(description = "显示的列字母") List<String> columns,
        @Schema(description = "匹配行和分页信息，排除全空行") PageResult<Row> rows,
        @Schema(description = "全部匹配行中参与求和的数值个数") int numericCount,
        @Schema(description = "精确十进制合计，未指定统计列时为空") String sum) {

    @Schema(description = "原表中的一行")
    public record Row(
            @Schema(description = "从 1 开始的实际行号") int number,
            @Schema(description = "按列顺序排列的单元格显示值") List<String> cells) {
    }
}
