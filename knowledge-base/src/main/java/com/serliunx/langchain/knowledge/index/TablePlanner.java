package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.TableAnalysis.*;

import java.util.*;
import java.util.regex.Pattern;

import static com.serliunx.langchain.knowledge.index.TableData.*;

/**
 * 将受支持的中文统计问题转换为白名单中的比较、分组与聚合操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class TablePlanner {
    private static final Pattern MONTH = Pattern.compile("(?:(\\d{4})\\s*年\\s*)?(\\d{1,2})\\s*月份?");
    private static final Pattern COMPARISON = Pattern.compile(
            "(大于等于|小于等于|不低于|不少于|至少|不高于|不超过|至多|大于|高于|超过|小于|低于|少于|等于|>=|<=|>|<|=)\\s*([+\\-]?[\\d,.]+%?)");
    private static final Pattern TEXT = Pattern.compile("(包含|等于|为)[:： ]*[“\"']?([^，,。?？\\s“”\"']{1,60})");
    private final TableData data;

    TablePlanner(TableData data) {
        this.data = data;
    }

    Plan plan(Request request) {
        String q = norm(request.question());
        if (q.length()>500) throw invalid("表格问题不能超过 500 字符");
        String group = blank(request.groupBy());
        String metric = blank(request.metric());
        String value = blank(request.rateValue());
        String sort = blank(request.sortBy());
        Aggregate agg = request.aggregate();
        List<Condition> filters = new ArrayList<>();
        if (request.filters()!=null) filters.addAll(request.filters());
        if (!q.isEmpty()) {
            boolean recognized = false;
            if (q.contains("对比") || q.contains("差异") || q.contains("比较")) {
                if (request.compare()==null) throw invalid("请先选择基准表和唯一键，再执行对比");
                recognized = true;
            }
            if (q.contains("退款率")) {
                recognized = true;
                if (agg == null) agg = Aggregate.RATE;
                if (metric == null) metric = require("退款状态","是否退款","售后状态","交易状态","订单状态","退款金额");
                if (group == null && q.contains("商品")) group = require("商品名称","商品名","商品","产品","商品id");
                if (value == null) value = "已退款";
            }
            if (agg == null) {
                if (contains(q,"平均","均值")) agg = Aggregate.AVG;
                else if (contains(q,"不同","去重")) agg = Aggregate.DISTINCT;
                else if (contains(q,"几笔","多少笔","多少条","几条","几单","多少单","多少个订单","多少订单","订单数","订单量","计数","行数","数量是多少")) agg = Aggregate.COUNT;
                else if (contains(q,"合计","总计","总额","求和","总和","总金额","汇总") || q.contains("销售额") && !COMPARISON.matcher(q).find()) agg = Aggregate.SUM;
                else if (contains(q,"最高","最大")) agg = Aggregate.MAX;
                else if (contains(q,"最低","最小")) agg = Aggregate.MIN;
                if (agg != null) recognized = true;
            }
            if (contains(q,"按月","各月","每月","逐月","按月份")) {
                if (group == null) group = "MONTH:"+dateField(q);
                recognized = true;
            } else if (q.contains("按") && group==null) {
                String by = q.substring(q.indexOf("按")+1);
                if (by.matches(".*(分组|统计|汇总|计算|求和|分别).*")) {
                    group = firstField(by.split("分组|统计|汇总|计算|求和|分别",2)[0],false);
                    if (group==null) throw invalid("无法识别分组字段，请用表格分组选项指定");
                    recognized = true;
                }
            }
            if (agg!=null && agg!=Aggregate.COUNT && metric==null) {
                metric = firstField(q, agg!=Aggregate.DISTINCT);
                if (metric==null && contains(q,"金额","销售额","销售总额","总额","价格","实付","收入")) {
                    metric = require("销售额","实付金额","订单金额","金额","实付","价格","收入");
                }
                if (metric==null) throw invalid("请指定要统计的数值列");
            }
            var month = MONTH.matcher(q);
            if (month.find()) {
                String text = month.group(1)==null ? month.group(2) : month.group(1)+"-"+"%02d".formatted(Integer.parseInt(month.group(2)));
                filters.add(new Condition(dateField(q),Operator.MONTH,text));
                if (month.find()) throw invalid("涉及多个月份，请手动设置日期上下限");
                recognized = true;
            }
            var matcher = COMPARISON.matcher(q);
            int previous = 0;
            while (matcher.find()) {
                String subject = q.substring(previous,matcher.start());
                String col = firstField(subject,true);
                if (col==null && contains(subject,"金额","销售额","实付","价格")) col = require("销售额","实付金额","金额","实付","价格");
                if (col==null) throw invalid("请在比较条件中指定实际的数字列名");
                Operator op = switch (matcher.group(1)) {
                    case "大于等于","不低于","不少于","至少",">=" -> Operator.GTE;
                    case "小于等于","不高于","不超过","至多","<=" -> Operator.LTE;
                    case "大于","高于","超过",">" -> Operator.GT;
                    case "小于","低于","少于","<" -> Operator.LT;
                    default -> Operator.EQ;
                };
                filters.add(new Condition(col,op,matcher.group(2)));
                previous = matcher.end();
                recognized = true;
            }
            if (previous==0) {
                var text = TEXT.matcher(q);
                if (text.find()) {
                    String col = firstField(q.substring(0,text.start()),false);
                    if (col!=null) {
                        filters.add(new Condition(col,"包含".equals(text.group(1)) ? Operator.CONTAINS : Operator.EQ,text.group(2)));
                        recognized = true;
                    }
                }
            }
            if (contains(q,"最高","最低","升序","降序","从大到小","从小到大","排序")) {
                if (sort==null) sort = agg==null ? firstField(q,false) : "VALUE";
                if (sort==null) throw invalid("无法识别排序字段，请使用实际表头");
                recognized = true;
            }
            if (!recognized) throw invalid("未识别这个问题，请按实际表头描述条件，或使用结构化筛选");
        }
        if (filters.size()>8) throw invalid("筛选条件不能超过 8 个");
        if (filters.stream().anyMatch(c -> c==null || c.column()==null || c.operator()==null
                || c.value()!=null && c.value().length()>512)) throw invalid("请检查筛选列、比较方式和值");
        if (group!=null) {
            group = group.regionMatches(true,0,"MONTH:",0,6) ? "MONTH:"+data.resolve(group.substring(6)) : data.resolve(group);
            if (agg==null) agg = Aggregate.COUNT;
        }
        if (agg!=null && agg!=Aggregate.COUNT && metric==null) throw invalid("当前聚合方式需要指定统计列");
        if (agg==Aggregate.RATE && value==null) throw invalid("请填写统计占比时需要匹配的字段值");
        if (metric!=null) metric=data.resolve(metric);
        if (sort!=null && !"VALUE".equalsIgnoreCase(sort)) sort=data.resolve(sort);
        else if (sort!=null && agg==null) throw invalid("按统计结果排序需要先选择聚合方法");
        else if (sort!=null) sort="VALUE";
        boolean desc = request.descending()!=null ? request.descending() : contains(q,"最高","降序","从大到小");
        return new Plan(filters.stream().map(c -> new Condition(data.resolve(c.column()),c.operator(),c.value())).toList(),
                group,agg,metric,value,sort,desc);
    }

    private String firstField(String q, boolean numeric) {
        return data.fields().stream().filter(f -> !numeric || f.type().equals("NUMBER") || f.type().equals("MIXED"))
                .filter(f -> q.contains(norm(f.label())))
                .max(Comparator.comparingInt(f -> f.label().length())).map(f -> data.resolve(f.label())).orElse(null);
    }

    private String require(String... labels) {
        for (String label : labels) {
            List<Field> candidates = data.fields().stream().filter(f -> norm(f.label()).contains(label)).toList();
            if (candidates.size()==1) return data.resolve(candidates.getFirst().label());
            if (candidates.stream().anyMatch(f -> norm(f.label()).equals(label))) return data.resolve(label);
        }
        throw invalid("没有唯一匹配的"+labels[0]+"列，请手动指定");
    }

    private String dateField(String q) {
        List<Field> dates = data.fields().stream().filter(f -> f.type().equals("DATE")).toList();
        for (Field f : dates) if (q.contains(norm(f.label()))) return data.resolve(f.label());
        if (dates.size()==1) return dates.getFirst().key();
        return require("下单时间","订单时间","支付时间","成交时间","日期","时间");
    }

    private static boolean contains(String q, String... choices) {
        for (String s : choices) if (q.contains(s)) return true;
        return false;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
