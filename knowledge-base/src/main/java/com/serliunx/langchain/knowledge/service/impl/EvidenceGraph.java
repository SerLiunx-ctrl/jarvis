package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.*;
import com.serliunx.langchain.knowledge.mapper.KnowledgeInsightMapper.Passage;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 从已发布切片抽取可核对的事实关系，使用实体索引检索多跳路径并发现相互矛盾的陈述。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class EvidenceGraph {
    private static final int MAX_EDGES = 8_000;
    private static final int MAX_PATHS = 500;
    private static final Pattern CLAUSE = Pattern.compile("[\\r\\n。！？;；|，,]+");
    private static final Pattern PREDICATE = Pattern.compile(
            "(?:不支持|不允许|不需要|不使用|不依赖|不包含|禁止|允许|属于|隶属于|位于|部署在|运行在|基于|"
            + "依赖于?|使用|采用|包含|支持|负责|管理|提供|连接到?|需要|适用[于]?|对应|集成|调用|"
            + "不超过|不得超过|必须为|应为|规定为|设置为|上限为|下限为|默认值为|限额为|版本为|"
            + "是|为|[:：=]|->|→|\\s+(?:uses|requires|calls|supports|contains|depends on|is|belongs to)\\s+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SIMPLE_FACT = Pattern.compile("(.{1,40}?(?:限额|上限|下限|费用|标准|期限|天数|版本|端口|金额|配额|时长|数量|价格))\\s*([0-9][0-9.]*\\s*\\S{0,10})");
    private static final Pattern NUMBER = Pattern.compile("^[¥￥$]?[0-9]+(?:[.,][0-9]+)*\\s*(?:%|[a-zA-Z\\p{IsHan}/]{0,10})$");
    private static final Pattern MARKUP = Pattern.compile("^[\\s*#>\\-·•、]{1,16}|[\\s*。!?！？]+$");
    private static final Pattern QUOTES = Pattern.compile("[《》【】「」“”\"'$`]");
    private final Map<String, String> labels = new LinkedHashMap<>();
    private final Map<String, List<String>> links = new LinkedHashMap<>();
    private final Map<String, Relation> edges = new LinkedHashMap<>();
    private final Map<String, Fact> singleton = new HashMap<>();
    private final Set<String> detected = new HashSet<>();
    private final List<Issue> conflicts = new ArrayList<>();
    private boolean limited;
    private final int scanned;

    EvidenceGraph(List<Passage> passages) {
        scanned = Math.min(2000,passages.size());
        limited = passages.size()>scanned;
        Set<UUID> documents = new HashSet<>();
        for (Passage p : passages.subList(0,scanned)) {
            if (p.shortened() || p.documentChunks()>128) limited = true;
            if (documents.add(p.documentId()) && documents.size()>500) limited = true;
            for (String raw : CLAUSE.split(p.content())) {
                if (edges.size()>=MAX_EDGES) {
                    limited = true;
                    return;
                }
                if (raw.length()<3) continue;
                String clause = raw.substring(0,Math.min(raw.length(),220)).strip();
                var match = PREDICATE.matcher(clause);
                if (match.find()) {
                    String subject = clause.substring(0,match.start());
                    String predicate = match.group().strip();
                    String object = clause.substring(match.end());
                    if (object.isBlank()) continue;
                    // 表格切片自带 A:名称 等列标记，不将列字母和每行的键值对当成实体关系。
                    if (p.sheetName()!=null && Set.of(":", "：", "=").contains(predicate)) continue;
                    fact(subject,predicate,object,p,clause);
                } else {
                    var shortForm = SIMPLE_FACT.matcher(clause);
                    if (shortForm.matches()) fact(shortForm.group(1),"为",shortForm.group(2),p,clause);
                }
            }
        }
    }

    private void fact(String subject, String predicate, String object, Passage p, String quote) {
        String from = clean(subject);
        String to = clean(object);
        if (from.isBlank() || to.isBlank() || from.length()>56 || to.length()>80) return;
        String a = key(from);
        String b = key(to);
        if (a.equals(b) || a.isEmpty() || b.isEmpty()) return;
        String relation = switch (predicate) {
            case ":", "：", "=", "应为", "必须为", "规定为", "设置为", "是" -> "为";
            case "隶属于" -> "属于";
            case "依赖于" -> "依赖";
            case "不允许" -> "禁止";
            case "不得超过" -> "不超过";
            default -> predicate;
        };
        var first = labels.computeIfAbsent(a,ignored -> from);
        var last = labels.computeIfAbsent(b,ignored -> to);
        var ref = origin(p,quote);
        String id = a+"\0"+relation+"\0"+b;
        Relation record = edges.get(id);
        if (record==null) {
            edges.put(id,new Relation(first,relation,last,1,ref));
            links.computeIfAbsent(a,ignored -> new ArrayList<>()).add(id);
            links.computeIfAbsent(b,ignored -> new ArrayList<>()).add(id);
        } else {
            edges.put(id,new Relation(first,relation,last,record.mentions()+1,record.evidence()));
        }
        if (conflicts.size()>=300) {
            limited=true;
            return;
        }
        String slot;
        String value;
        String reason;
        if (Set.of("禁止","允许","支持","不支持","使用","不使用","依赖","不依赖","需要","不需要","包含","不包含").contains(relation)) {
            boolean negative = relation.startsWith("不") || relation.equals("禁止");
            String verb = relation.equals("禁止") ? "允许" : relation.replaceFirst("^不","");
            slot = a+"\0"+verb+"\0"+b;
            reason = from+" 对“"+to+"”的"+verb+"规则不一致";
            value = negative ? "否" : "是";
        } else if (Set.of("不超过","上限为","下限为","限额为","默认值为","版本为").contains(relation)
                || relation.equals("为") && (NUMBER.matcher(b).matches()
                || a.matches(".*(?:负责人|地址|端口|版本|上限|下限|限额|状态|期限|日期|价格|标准|邮箱|默认值)$"))) {
            slot = a+"\0"+relation;
            reason = from+" 的取值不一致";
            value = b;
        } else return;
        Fact prior = singleton.putIfAbsent(slot,new Fact(value,ref));
        if (prior!=null && !prior.value.equals(value) && !prior.origin.documentId().equals(p.documentId())
                && detected.add(slot+"\0"+value+"\0"+p.documentId())) {
            conflicts.add(new Issue("潜在冲突",reason,null,prior.origin,ref));
        }
    }

    List<Issue> conflicts() {
        return conflicts;
    }

    boolean limited() {
        return limited;
    }

    Graph traverse(String question, int hops, PageQuery page) {
        String q = key(question);
        Comparator<String> rank = Comparator.<String>comparingInt(s -> s.equals(q) ? 3 : q.contains(s) ? 2 : 1)
                .thenComparingInt(s -> links.get(s).size()).thenComparingInt(String::length).reversed();
        List<String> seeds = labels.keySet().stream()
                .filter(k -> q.isEmpty() || k.contains(q) || q.contains(k) && k.length()>=2 || k.equals(q))
                .sorted(rank).limit(q.isEmpty()?6:12).toList();
        Set<String> visited = new HashSet<>();
        List<Chain> paths = new ArrayList<>();
        var queue = new ArrayDeque<Step>();
        for (var seed : seeds) queue.add(new Step(List.of(seed),List.of()));
        while (!queue.isEmpty() && paths.size()<MAX_PATHS) {
            var step = queue.removeFirst();
            String at = step.nodes.getLast();
            for (String id : links.get(at)) {
                Relation relation = edges.get(id);
                String next = key(relation.source()).equals(at) ? key(relation.target()) : key(relation.source());
                if (step.nodes.contains(next)) continue;
                List<String> nodes = append(step.nodes,next);
                List<Relation> chain = append(step.edges,relation);
                String forward = pathKey(chain);
                String reverse = pathKey(chain.reversed());
                if (!visited.add(forward.compareTo(reverse)<0 ? forward : reverse)) continue;
                paths.add(new Chain(nodes.stream().map(labels::get).toList(),chain));
                if (chain.size()<hops) queue.add(new Step(nodes,chain));
                if (paths.size()>=MAX_PATHS) break;
            }
        }
        paths.sort(Comparator.<Chain>comparingLong(c -> c.entities().stream()
                        .filter(v -> q.contains(key(v))).count()).reversed()
                .thenComparingInt(c -> c.relations().size()));
        return new Graph(scanned,limited || paths.size()>=MAX_PATHS,labels.size(),edges.size(),
                seeds.stream().map(labels::get).toList(),page(page,paths));
    }

    static <T> PageResult<T> page(PageQuery page, List<T> values) {
        int start = (int)Math.min((page.page()-1L)*page.size(),values.size());
        return new PageResult<>(values.subList(start,Math.min(values.size(),start+page.size())),
                page.page(),page.size(),values.size());
    }

    static Origin origin(Passage p,String text) {
        return new Origin(p.documentId(),p.fileName(),p.revision(),p.chunkId(),p.chunkIndex(),
                p.pageNumber(),p.sheetName(),p.cellRange(),text);
    }

    private static String pathKey(List<Relation> chain) {
        var key = new StringBuilder();
        for (Relation edge : chain) {
            key.append(edge.source()).append('\0').append(edge.predicate()).append('\0').append(edge.target()).append('\0');
        }
        return key.toString();
    }

    private static <T> List<T> append(List<T> values,T extra) {
        var result = new ArrayList<>(values);
        result.add(extra);
        return List.copyOf(result);
    }

    private static String key(String value) {
        return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+","");
    }

    private static String clean(String text) {
        return QUOTES.matcher(MARKUP.matcher(text.strip()).replaceAll("")).replaceAll("").strip();
    }

    private record Fact(String value, Origin origin) {}
    private record Step(List<String> nodes, List<Relation> edges) {}
}
