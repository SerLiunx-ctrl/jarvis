package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.framework.common.web.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 定义在指定知识库文档上执行的只读表格查询、比较和可追溯的统计结果。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class TableAnalysis {
    private TableAnalysis() {}

    @Schema(name="TableSheetSource",description="知识库内可用的表格文档")
    public record SheetSource(
            @Schema(description="文档引用标识") UUID id,
            @Schema(description="原文件名") String fileName) {}

    @Schema(name = "TableQuery", description = "Excel 原表查询。列可填写字母或唯一表头，显式参数优先于问题推断。")
    public record Request(
            @Schema(description = "知识库标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID knowledgeBaseId,
            @Schema(description = "该库的 Excel 文档引用标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID documentId,
            @Schema(description = "工作表名称，默认首张可见表") String sheetName,
            @Schema(description = "表头行号，从 1 开始，0 表示无表头，默认自动识别") Integer headerRow,
            @Schema(description = "可选中文问题，例如按商品统计金额，并按金额降序排列") String question,
            @Schema(description = "显示列，最多 64 个，默认前 64 个有数据的列") List<String> columns,
            @Schema(description = "同时生效的条件，最多 8 个") List<Condition> filters,
            @Schema(description = "分组列，按月分组可填写 MONTH:下单时间") String groupBy,
            @Schema(description = "统计方法，提供分组但无统计方法时按行计数") Aggregate aggregate,
            @Schema(description = "统计值所在的列，COUNT 可省略") String metric,
            @Schema(description = "RATE 统计该列等于此值的行占比，结果单位为百分比") String rateValue,
            @Schema(description = "排序列，使用 VALUE 时按统计结果排序") String sortBy,
            @Schema(description = "是否降序，默认升序") Boolean descending,
            @Schema(description = "对比时当前表的唯一键列，默认为首个可见列") String key,
            @Schema(description = "以该表为基准对比，不能与聚合同时使用") Compare compare,
            @Schema(description = "仅展示有变动的行，默认关闭") Boolean differencesOnly,
            @Schema(description = "页码，默认 1") Integer page,
            @Schema(description = "每页条数，默认 20，最多 100") Integer size) {}

    @Schema(name = "TableComparisonSource", description = "同库的基准工作表")
    public record Compare(
            @Schema(description = "基准文档引用标识，可选择同一文档的另一张表") UUID documentId,
            @Schema(description = "工作表名称") String sheetName,
            @Schema(description = "表头行号") Integer headerRow,
            @Schema(description = "该表的唯一键列，默认与当前表同名") String key) {}

    @Schema(name = "TableCondition", description = "按表头或列字母进行筛选")
    public record Condition(
            @Schema(description = "字段") String column,
            @Schema(description = "比较方式") Operator operator,
            @Schema(description = "比较值，日期用 yyyy-MM-dd，月份用 yyyy-MM 或 1 到 12") String value) {}

    @Schema(description = "COUNT 行数、DISTINCT 去重个数、SUM 合计、AVG 平均、MIN 最小、MAX 最大、RATE 占比")
    public enum Aggregate { COUNT, DISTINCT, SUM, AVG, MIN, MAX, RATE }

    @Schema(description = "文本、数值、日期或空值比较")
    public enum Operator { EQ, NE, CONTAINS, GT, GTE, LT, LTE, MONTH, EMPTY, NOT_EMPTY }

    @Schema(name = "TableFieldInfo", description = "工作表字段与类型")
    public record Field(
            @Schema(description = "原始列字母") String key,
            @Schema(description = "表头，未识别时为列字母") String label,
            @Schema(description = "NUMBER、DATE、TEXT、BOOLEAN、MIXED 或 EMPTY") String type) {}

    @Schema(name = "TablePlan", description = "实际执行的查询条件")
    public record Plan(
            @Schema(description = "实际生效的筛选条件") List<Condition> filters,
            @Schema(description = "分组列") String groupBy,
            @Schema(description = "统计方法") Aggregate aggregate,
            @Schema(description = "统计列") String metric,
            @Schema(description = "匹配值") String rateValue,
            @Schema(description = "排序字段") String sortBy,
            @Schema(description = "降序") boolean descending) {}

    @Schema(name = "TableComparison", description = "以基准表为旧版的逐行差异")
    public record Difference(
            @Schema(description = "新增、移除、变更或相同") String status,
            @Schema(description = "基准工作表名称") String sheetName,
            @Schema(description = "基准表对应位置，当前新增行没有该位置") String cellRange,
            @Schema(description = "按当前表列字母列出的基准表旧值；额外列以表头标识") Map<String,String> previous) {}

    @Schema(name = "TableEvidenceRow", description = "原文行和可选的变更证据")
    public record Detail(
            @Schema(description = "来源文档，移除项来自基准文档") UUID documentId,
            @Schema(description = "工作表") String sheetName,
            @Schema(description = "原始行所在的 A1 单元格范围") String cellRange,
            @Schema(description = "原始行号") int rowNumber,
            @Schema(description = "显示列字母到原始显示值") Map<String,String> cells,
            @Schema(description = "比较结果") Difference comparison) {}

    @Schema(name = "TableGroup", description = "统计所有匹配数据，不受明细分页影响")
    public record Group(
            @Schema(description = "分组值") String group,
            @Schema(description = "精确十进制结果，空集合的平均值、极值为空") String value,
            @Schema(description = "匹配行数") int count,
            @Schema(description = "实际参与统计的行数") int included,
            @Schema(description = "第一条贡献行的 A1 范围，明细可翻页查看") String cellRange) {}

    @Schema(name = "TableSummary", description = "跨页统计与表格差异总数")
    public record Summary(
            @Schema(description = "对所有匹配行的总体统计") Group total,
            @Schema(description = "新增数") int added,
            @Schema(description = "变更数") int changed,
            @Schema(description = "移除数") int removed,
            @Schema(description = "未变数") int unchanged) {}

    @Schema(name = "TableQueryResult", description = "表头识别、分页查询和统计结果")
    public record Result(
            @Schema(description = "可见工作表名称") List<String> sheets,
            @Schema(description = "当前选中表") String sheetName,
            @Schema(description = "基准文档的工作表名称") List<String> comparisonSheets,
            @Schema(description = "可见字段及类型") List<Field> columns,
            @Schema(description = "表头行号，0 表示无表头") int headerRow,
            @Schema(description = "实际执行条件") Plan plan,
            @Schema(description = "当前筛选的记录数") int matchedRows,
            @Schema(description = "原始行分页，未对照时按单表返回") PageResult<Detail> rows,
            @Schema(description = "各分组结果分页") PageResult<Group> groups,
            @Schema(description = "全部匹配记录的统计") Summary summary,
            @Schema(description = "表头、数据类型与公式提示") List<String> warnings) {}
}
