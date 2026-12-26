package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.Issue;
import com.serliunx.langchain.knowledge.mapper.KnowledgeInsightMapper.Passage;
import java.text.Normalizer;
import java.util.*;

/**
 * 对可见完整正文生成三字片段集合，通过候选筛选和 Jaccard 比较发现近重复内容。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class InsightQuality {
    private static final double THRESHOLD = 0.78;
    private static final int MAX_ISSUES = 300;
    private static final long MAX_STEPS = 18_000_000;
    private boolean limited;

    boolean limited() {
        return limited;
    }

    List<Issue> duplicates(List<Passage> pieces) {
        var byDocument = new LinkedHashMap<UUID,List<Passage>>();
        for (Passage p : pieces) byDocument.computeIfAbsent(p.documentId(),ignored -> new ArrayList<>()).add(p);
        List<Signature> signatures = new ArrayList<>();
        for (var rows : byDocument.values()) {
            if (rows.size()!=rows.getFirst().documentChunks() || rows.size()>128 || rows.stream().anyMatch(Passage::shortened)) {
                limited = true;
                continue;
            }
            var text = new StringBuilder();
            for (var p : rows) text.append(p.content());
            String body = Normalizer.normalize(text,Normalizer.Form.NFKC)
                    .toLowerCase(Locale.ROOT).replaceAll("[\\p{Z}\\s]+","");
            if (!body.isBlank()) signatures.add(signature(rows.getFirst(),body));
        }
        signatures.sort(Comparator.comparingInt(s -> s.grams.length));
        long steps = 0;
        var result = new ArrayList<Issue>();
        outer:
        for (int i=0;i<signatures.size();i++) {
            Signature a = signatures.get(i);
            for (int j=i+1;j<signatures.size();j++) {
                Signature b = signatures.get(j);
                if (b.grams.length*THRESHOLD>a.grams.length) break;
                if ((steps+=a.grams.length+b.grams.length)>MAX_STEPS || result.size()>=MAX_ISSUES) {
                    limited=true;
                    break outer;
                }
                boolean exact = a.text.equals(b.text);
                if (!exact && a.grams.length<10) continue;
                double similarity = exact ? 1 : similarity(a.grams,b.grams);
                if (similarity<THRESHOLD) continue;
                result.add(new Issue(exact ? "正文重复" : "近似正文",
                        exact ? "去除空白并统一全半角后，启用的切片正文完全一致"
                                : "三字片段集合相似，顺序或少量数字差异可能影响含义，请核对原文",
                        similarity, EvidenceGraph.origin(a.first,preview(a.first)),EvidenceGraph.origin(b.first,preview(b.first))));
            }
        }
        result.sort(Comparator.comparingDouble(Issue::similarity).reversed());
        return result;
    }

    private static Signature signature(Passage first,String text) {
        var grams = new long[Math.max(0,text.length()-2)];
        for (int i=0;i<grams.length;i++) {
            grams[i]=((long)text.charAt(i)<<32) | ((long)text.charAt(i+1)<<16) | text.charAt(i+2);
        }
        Arrays.sort(grams);
        int distinct=0;
        for (long gram : grams) {
            if (distinct==0 || grams[distinct-1]!=gram) grams[distinct++]=gram;
        }
        return new Signature(first,text,Arrays.copyOf(grams,distinct));
    }

    private static double similarity(long[] left,long[] right) {
        int i=0, j=0, matches=0;
        while (i<left.length && j<right.length) {
            if (left[i]==right[j]) {
                i++;
                j++;
                matches++;
            } else if (left[i]<right[j]) i++;
            else j++;
        }
        return matches/(double)(left.length+right.length-matches);
    }

    private static String preview(Passage passage) {
        return passage.content().substring(0,Math.min(160,passage.content().length()));
    }

    private record Signature(Passage first,String text,long[] grams) {}
}
