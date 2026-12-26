package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse.Edge;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse.Evidence;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse.Node;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 从标题和正文提取技术词、中文短语及相邻双字，按切片去重计算共现频次。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class KnowledgeCooccurrenceGraph {

    static final int LIMIT = 500;
    private static final Pattern TERM = Pattern.compile("\\p{IsHan}+|[a-z][a-z0-9]*(?:[._-][a-z0-9]+)*");
    private static final Pattern PHRASE_BREAK = Pattern.compile(
            "以及|并且|或者|通过|如果|可以|需要|进行|包含|用于|使用|负责|之后|之前|[与和的]");
    private static final Set<String> STOP = Set.of("the", "and", "for", "with", "from", "are", "this",
            "一个", "没有", "我们", "包括", "请确认", "请注意", "以下", "其他", "相关", "同时", "部分", "这些");

    private KnowledgeCooccurrenceGraph() {
    }

    static KnowledgeGraphResponse build(List<Evidence> rows, String query) {
        Map<String, List<Evidence>> terms = new HashMap<>();
        Map<Pair, List<Evidence>> pairs = new HashMap<>();
        for (var row : rows.stream().limit(LIMIT).toList()) {
            var words = new LinkedHashSet<String>();
            if (!query.isEmpty()) words.add(normalize(query));
            String input = normalize(Objects.toString(row.headingPath(), "") + " " + row.excerpt());
            // 先拆分中文并列短语，避免在连词两侧拼出没有独立含义的双字。
            var matcher = TERM.matcher(PHRASE_BREAK.matcher(input).replaceAll(" "));
            var fragments = new LinkedHashSet<String>();
            while (matcher.find() && words.size() < 16) {
                String word = matcher.group();
                int length = word.codePointCount(0, word.length());
                if (length < 2 || STOP.contains(word)) continue;
                if (Character.UnicodeScript.of(word.codePointAt(0)) == Character.UnicodeScript.HAN && length > 8) {
                    int[] chars = word.codePoints().limit(64).toArray();
                    for (int i = 1; i < chars.length && fragments.size() < 24; i++) {
                        String fragment = new String(chars, i - 1, 2);
                        if (!STOP.contains(fragment)) fragments.add(fragment);
                    }
                } else if (length <= 48) {
                    words.add(word);
                }
            }
            words.addAll(fragments);
            var names = words.stream().limit(16).sorted().toList();
            var evidence = new Evidence(row.documentId(), row.fileName(), row.chunkId(), row.chunkIndex(),
                    row.headingPath(), row.excerpt().codePoints().limit(200)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                terms.computeIfAbsent(name, ignored -> new ArrayList<>()).add(evidence);
                for (int j = i + 1; j < names.size(); j++) {
                    pairs.computeIfAbsent(new Pair(name, names.get(j)), ignored -> new ArrayList<>()).add(evidence);
                }
            }
        }
        var nodes = terms.entrySet().stream()
                .map(e -> new Node(e.getKey(), e.getValue().size(), examples(e.getValue())))
                .sorted(Comparator.comparing((Node node) -> !node.term().equals(normalize(query)))
                        .thenComparing(Comparator.comparingInt(Node::count).reversed()).thenComparing(Node::term))
                .limit(20).toList();
        var visible = nodes.stream().map(Node::term).collect(Collectors.toSet());
        var edges = pairs.entrySet().stream()
                .filter(e -> visible.contains(e.getKey().first) && visible.contains(e.getKey().second))
                .map(e -> new Edge(e.getKey().first, e.getKey().second, e.getValue().size(), examples(e.getValue())))
                .sorted(Comparator.comparing((Edge edge) -> !edge.source().equals(normalize(query))
                                && !edge.target().equals(normalize(query)))
                        .thenComparing(Comparator.comparingInt(Edge::count).reversed())
                        .thenComparing(Edge::source).thenComparing(Edge::target))
                .limit(60).toList();
        return new KnowledgeGraphResponse(Math.min(LIMIT, rows.size()), rows.size() > LIMIT, nodes, edges);
    }

    private static List<Evidence> examples(List<Evidence> rows) {
        return List.copyOf(rows.subList(0, Math.min(rows.size(), 3)));
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private record Pair(String first, String second) {
    }
}
