package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 指定 Excel 的工作表、列投影、组合筛选和分页定位条件。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "Excel 结构化检索，同一行必须满足所有筛选条件")
public record SpreadsheetQuery(
        @Schema(description = "账号文件标识") UUID fileId,
        @Schema(description = "工作表名称，默认首张工作表") String sheetName,
        @Schema(description = "按顺序显示的列字母或唯一表头，最多 64 列，默认前 64 个有数据的列") List<String> columns,
        @Schema(description = "筛选条件，最多 8 项") List<Filter> filters,
        @Schema(description = "对全部匹配行求和的列字母或唯一表头，忽略日期和非数值") String sumColumn,
        @Schema(description = "定位到指定的原始行所在页，优先于 page") Integer locateRow,
        @Schema(description = "页码，默认 1") Integer page,
        @Schema(description = "每页条数，默认 20，最多 100") Integer size) {

    @Schema(name = "SpreadsheetFilter", description = "文本比较忽略大小写，数值比较采用实际数值，日期起止均含当日")
    public record Filter(
            @Schema(description = "列字母或首个非空行中的唯一文字表头") String column,
            @Schema(description = "包含、相等、大小比较、日期比较、为空或有值") Operator operator,
            @Schema(description = "比较值，日期采用 yyyy-MM-dd，判空时可省略") String value) {
    }

    public enum Operator {
        CONTAINS, EQUALS, GT, GTE, LT, LTE, DATE_FROM, DATE_TO, DATE_EQUALS, EMPTY, NOT_EMPTY
    }
}
