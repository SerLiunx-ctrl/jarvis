package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.TableAnalysis.*;
import com.serliunx.langchain.knowledge.index.TableData.DataRow;
import com.serliunx.langchain.knowledge.index.TableData.Value;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Predicate;

import static com.serliunx.langchain.knowledge.index.TableData.*;

/**
 * 按白名单查询计划执行工作表统计、类型安全筛选、排序及按唯一键对比，查询不接受 SQL。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class StructuredTableEngine {
    private final TableData source;
    private final Plan plan;
    private final Request request;
    private final List<String> columns;
    private final PageQuery page;
    private final List<Predicate<DataRow>> tests;
    private final Set<String> warnings;

    /** 只读解析指定工作表，先限制文件大小和原文字符数，再核对字段与操作。 */
    public StructuredTableEngine(InputStream input, int limit, String format, Request request) throws IOException {
        this.request = request;
        page = new PageQuery(request.page()==null ? 1 : request.page(), request.size()==null ? 20 : request.size());
        source = KnowledgeDocumentInput.withFile(input,limit,
                file -> TableData.read(file,format,request.documentId(),request.sheetName(),request.headerRow()));
        this.plan = new TablePlanner(source).plan(request);
        if (request.columns()!=null && request.columns().size()>64) throw invalid("最多显示 64 列");
        columns = request.columns()==null || request.columns().isEmpty()
                ? source.fields().stream().map(Field::key).limit(64).toList()
                : request.columns().stream().map(source::resolve).toList();
        if (columns.stream().distinct().count()!=columns.size()) throw invalid("显示列不能重复");
        tests = plan.filters().stream().map(this::filter).toList();
        warnings = new LinkedHashSet<>(source.warnings());
        if (source.fields().size()>64 && (request.columns()==null || request.columns().isEmpty())) {
            warnings.add("明细仅显示前 64 列，可以指定显示字段");
        }
    }

    /** 先筛选和排序全部有效行，再生成跨页统计与当前页原文。 */
    public Result query() {
        var selected = new ArrayList<DataRow>();
        for (DataRow row : source.rows()) if (match(row)) selected.add(row);
        sort(selected);
        List<Group> groups = new ArrayList<>();
        Group summary = null;
        if (plan.aggregate()!=null) {
            var buckets = new LinkedHashMap<String,Stats>();
            var total = new Stats();
            for (DataRow row : selected) {
                total.accept(row);
                if (plan.groupBy()!=null) {
                    buckets.computeIfAbsent(group(row), key -> new Stats()).accept(row);
                    if (buckets.size()>20_000) throw invalid("分组超过 2 万个，请增加筛选条件或改用较粗粒度分组");
                }
            }
            summary = total.group("全部");
            buckets.forEach((name,stats) -> groups.add(stats.group(name)));
            if ("VALUE".equals(plan.sortBy())) {
                Comparator<BigDecimal> order = plan.descending() ? Comparator.reverseOrder() : Comparator.naturalOrder();
                groups.sort(Comparator.comparing(row -> row.value()==null ? null : new BigDecimal(row.value()),
                        Comparator.nullsLast(order)));
            }
        }
        var rows = slice(selected).stream().map(row -> detail(source,row,values(row),null)).toList();
        return result(rows,selected.size(),groups,new Summary(summary,0,0,0,0),List.of());
    }

    /** 比对同库授权的另一份工作表，拼接全量唯一键并标记新增、移除、变更和一致的记录。 */
    public Result compare(InputStream input, int limit, String format) throws IOException {
        Compare right = request.compare();
        if (right==null || plan.aggregate()!=null) throw invalid("对比时需指定基准表，并关闭聚合");
        TableData previous = KnowledgeDocumentInput.withFile(input,limit,
                file -> TableData.read(file,format,right.documentId(),right.sheetName(),right.headerRow()));
        if (source.documentId().equals(previous.documentId()) && source.name().equals(previous.name())) {
            throw invalid("请选择不同的工作表或文档");
        }
        warnings.addAll(previous.warnings());
        String key = request.key()==null ? source.fields().getFirst().key() : source.resolve(request.key());
        String oldKey = previous.resolve(right.key()==null ? source.label(key) : right.key());
        Map<String,String> alignment = new LinkedHashMap<>();
        for (String column : columns) {
            if (column.equals(key)) {
                alignment.put(column,oldKey);
                continue;
            }
            var old = previous.fields().stream().filter(f -> !oldKey.equals(f.key())
                    && norm(f.label()).equals(norm(source.label(column)))).toList();
            if (old.size()>1) throw invalid("基准表存在重复表头，无法对齐列“"+source.label(column)+"”");
            if (!old.isEmpty()) alignment.put(column,old.getFirst().key());
            else warnings.add("基准表缺少当前字段“"+source.label(column)+"”");
        }
        alignment.put(key,oldKey);
        if (previous.fields().stream().anyMatch(f -> !alignment.containsValue(f.key()))) {
            warnings.add("仅比较当前表选择的字段，忽略基准表的额外列");
        }
        if (plan.filters().stream().anyMatch(c -> !alignment.containsKey(c.column()))) {
            throw invalid("对比的筛选列必须在显示列中，并在两张表中均存在");
        }
        if (plan.sortBy()!=null && !alignment.containsKey(plan.sortBy())) {
            throw invalid("对比的排序列必须在两张表中均存在");
        }
        var current = keyed(source,key);
        var baseline = keyed(previous,oldKey);
        Map<Integer,Pair> pairs = new HashMap<>();
        var display = new ArrayList<DataRow>();
        int added=0, changed=0, removed=0, unchanged=0;
        for (var item : current.entrySet()) {
            DataRow row = item.getValue();
            DataRow old = baseline.remove(item.getKey());
            if (!match(row)) continue;
            String status;
            if (old==null) {
                added++;
                status="新增";
            } else if (columns.stream().anyMatch(k -> !row.at(k).canonical().equals(aligned(old,alignment,k).canonical()))) {
                changed++;
                status="变更";
            } else {
                unchanged++;
                if (Boolean.TRUE.equals(request.differencesOnly())) continue;
                status="相同";
            }
            pairs.put(row.number(),new Pair(status,old));
            display.add(row);
        }
        long allocated = 0;
        for (DataRow old : baseline.values()) {
            // 负行号只用作本次对比的内部键。响应总是带基准表原始行号和单元格范围。
            var mapped = new LinkedHashMap<String,Value>();
            alignment.forEach((k,v) -> {
                Value cell = old.at(v);
                if (!cell.blank()) mapped.put(k,cell);
            });
            if ((allocated+=mapped.size())>KnowledgeSpreadsheetReader.MAX_CELLS) throw invalid("对比字段过多");
            var row = new DataRow(-old.number(),mapped);
            if (!match(row)) continue;
            removed++;
            pairs.put(row.number(),new Pair("移除",old));
            display.add(row);
        }
        sort(display);
        var details = slice(display).stream().map(row -> {
            Pair pair = pairs.get(row.number());
            var old = pair.before;
            var differences = new LinkedHashMap<String,String>();
            if (old!=null && row.number()>0) {
                for (var col : columns) {
                    var value = aligned(old,alignment,col);
                    if (!value.canonical().equals(row.at(col).canonical())) differences.put(col,value.text());
                }
            }
            var diff = new Difference(pair.status,previous.name(),old==null ? null : old.range(),differences);
            return row.number()<0 ? detail(previous,old,values(row),diff) : detail(source,row,values(row),diff);
        }).toList();
        return result(details,display.size(),List.of(),new Summary(null,added,changed,removed,unchanged),previous.sheets());
    }

    private Value aligned(DataRow row, Map<String,String> alignment, String key) {
        return alignment.containsKey(key) ? row.at(alignment.get(key)) : Value.EMPTY;
    }

    private Map<String,DataRow> keyed(TableData sheet, String field) {
        var result = new LinkedHashMap<String,DataRow>();
        for (var row : sheet.rows()) {
            String key = row.at(field).canonical();
            if (key.isEmpty() || result.put(key,row)!=null) {
                throw invalid("工作表“"+sheet.name()+"”第 "+row.number()+" 行的唯一键为空或重复，请更换对比列");
            }
        }
        return result;
    }

    private Result result(List<Detail> rows, int matched, List<Group> groups, Summary summary, List<String> oldSheets) {
        return new Result(source.sheets(),source.name(),oldSheets,source.fields(),source.header(),plan,matched,
                new PageResult<>(rows,page.page(),page.size(),matched),
                new PageResult<>(slice(groups),page.page(),page.size(),groups.size()),summary,List.copyOf(warnings));
    }

    private <T> List<T> slice(List<T> values) {
        long start = (long)(page.page()-1)*page.size();
        if (start>=values.size()) return List.of();
        return values.subList((int)start,Math.min(values.size(),(int)start+page.size()));
    }

    private Detail detail(TableData table, DataRow row, Map<String,String> values, Difference diff) {
        return new Detail(table.documentId(),table.name(),row.range(),row.number(),values,diff);
    }

    private Map<String,String> values(DataRow row) {
        var map = new LinkedHashMap<String,String>();
        for (String key : columns) map.put(key,row.at(key).text());
        return map;
    }

    private void sort(List<DataRow> rows) {
        if (plan.sortBy()==null || "VALUE".equals(plan.sortBy())) return;
        String key = plan.sortBy();
        Comparator<Value> cmp = Comparator.comparing(Value::type)
                .thenComparing(Value::number,Comparator.nullsLast(BigDecimal::compareTo))
                .thenComparing(Value::date,Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Value::text,String.CASE_INSENSITIVE_ORDER);
        Comparator<Value> order = plan.descending() ? cmp.reversed() : cmp;
        rows.sort(Comparator.comparing((DataRow row) -> row.at(key).blank())
                .thenComparing(row -> row.at(key),order));
    }

    private boolean match(DataRow row) {
        for (var condition : tests) if (!condition.test(row)) return false;
        return true;
    }

    private Predicate<DataRow> filter(Condition c) {
        String key = c.column();
        String text = norm(c.value());
        if (c.operator()==Operator.EMPTY) return row -> row.at(key).blank();
        if (c.operator()==Operator.NOT_EMPTY) return row -> !row.at(key).blank();
        if (text.isBlank()) throw invalid("请输入筛选值");
        if (c.operator()==Operator.CONTAINS) return row -> norm(row.at(key).text()).contains(text);
        if (c.operator()==Operator.MONTH) {
            try {
                if (text.contains("-")) {
                    YearMonth ym = YearMonth.parse(text);
                    return row -> row.at(key).date()!=null && YearMonth.from(row.at(key).date()).equals(ym);
                }
                int month = Integer.parseInt(text);
                if (month<1 || month>12) throw invalid("月份须在 1 至 12 之间");
                return row -> row.at(key).date()!=null && row.at(key).date().getMonthValue()==month;
            } catch (DateTimeException | NumberFormatException failure) {
                throw invalid("月份请填写 yyyy-MM 或 1 至 12");
            }
        }
        var amount = decimal(text);
        var time = date(text);
        if (c.operator()!=Operator.EQ && c.operator()!=Operator.NE && amount==null && time==null) {
            throw invalid("范围比较仅支持数字或 yyyy-MM-dd 日期");
        }
        return row -> {
            Value v = row.at(key);
            if (v.blank()) return false;
            int cmp;
            if (v.date()!=null && time!=null) cmp = v.date().compareTo(time);
            else if (v.number()!=null && amount!=null && !v.text().matches("0\\d+") && !text.matches("0\\d+"))
                cmp = v.number().compareTo(amount);
            else if (c.operator()==Operator.EQ || c.operator()==Operator.NE) cmp = norm(v.text()).compareTo(text);
            else return false;
            return switch (c.operator()) {
                case EQ -> cmp==0;
                case NE -> cmp!=0;
                case GT -> cmp>0;
                case GTE -> cmp>=0;
                case LT -> cmp<0;
                case LTE -> cmp<=0;
                default -> false;
            };
        };
    }

    private String group(DataRow row) {
        if (plan.groupBy().startsWith("MONTH:")) {
            Value v = row.at(plan.groupBy().substring(6));
            if (v.date()==null) return "无有效日期";
            return YearMonth.from(v.date()).toString();
        }
        Value v = row.at(plan.groupBy());
        return v.blank() ? "空白" : v.text();
    }

    private record Pair(String status, DataRow before) {}

    private final class Stats {
        private int count;
        private int included;
        private BigDecimal result;
        private Set<String> distinct;
        private int positive;
        private String first;

        void accept(DataRow row) {
            count++;
            Aggregate agg = plan.aggregate();
            if (agg!=Aggregate.COUNT) {
                Value v = row.at(plan.metric());
                if (agg==Aggregate.RATE) {
                    if (isPositive(v)) positive++;
                } else if (v.blank()) return;
                else if (agg==Aggregate.DISTINCT) {
                    if (distinct==null) distinct = new HashSet<>();
                    distinct.add(v.canonical());
                } else {
                    if (v.number()==null) return;
                    if (result==null) result = v.number();
                    else if (agg==Aggregate.MAX) result=result.max(v.number());
                    else if (agg==Aggregate.MIN) result=result.min(v.number());
                    else result=result.add(v.number());
                }
            }
            included++;
            if (first==null) first=row.range();
        }

        private boolean isPositive(Value v) {
            if ("已退款".equals(plan.rateValue()) && norm(request.question()).contains("退款率")) {
                if (v.number()!=null) return v.number().signum()>0;
                return Set.of("已退款","退款成功","退款完成","是","true","已全额退款","已部分退款").contains(norm(v.text()));
            }
            return norm(v.text()).equals(norm(plan.rateValue()));
        }

        Group group(String name) {
            if (included<count) warnings.add("统计中忽略了空白或非数值，实际参与行数见结果");
            BigDecimal v = switch (plan.aggregate()) {
                case COUNT -> BigDecimal.valueOf(count);
                case DISTINCT -> BigDecimal.valueOf(distinct==null ? 0 : distinct.size());
                case RATE -> count==0 ? null : BigDecimal.valueOf(100L*positive)
                        .divide(BigDecimal.valueOf(count),6,RoundingMode.HALF_UP);
                case AVG -> included==0 ? null : result.divide(BigDecimal.valueOf(included),8,RoundingMode.HALF_UP);
                case SUM -> result==null ? BigDecimal.ZERO : result;
                case MIN, MAX -> result;
            };
            return new Group(name,v==null ? null : v.stripTrailingZeros().toPlainString(),count,included,first);
        }
    }
}
