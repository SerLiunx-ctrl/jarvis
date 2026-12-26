package com.serliunx.langchain.knowledge.index;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.scoring.ScoringModel;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 在本地按查询词覆盖率和融合名次为知识库切片评分，兼顾中文短语和技术词。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
final class KnowledgeSearchScoringModel implements ScoringModel {

    static final String HEADING_PATH = "headingPath";
    private static final String WORD = "[\\p{L}\\p{N}&&[^\\p{IsHan}]]+";
    private static final Pattern TERMS = Pattern.compile("\\p{IsHan}+|" + WORD + "(?:[-_.]" + WORD + ")*");
    private static final Pattern COMPOUND_SEPARATOR = Pattern.compile("[._-]");

    /**
     * 给标题或正文覆盖较多查询词的候选提权，保留倒数排名融合提供的排序依据。
     *
     * @param segments LangChain4j 按融合名次排序的候选切片
     * @param query 用户输入的检索问题
     * @return 与候选切片一一对应的本地重排分数
     */
    @Override
    public Response<List<Double>> scoreAll(List<TextSegment> segments, String query) {
        Set<String> queryTerms = terms(query, false);
        if (queryTerms.isEmpty()) {
            return Response.from(Collections.nCopies(segments.size(), 0.0));
        }

        List<Double> scores = new ArrayList<>(segments.size());
        for (int rank = 0; rank < segments.size(); rank++) {
            TextSegment segment = segments.get(rank);
            Set<String> heading = terms(segment.metadata().getString(HEADING_PATH), true);
            Set<String> body = terms(segment.text(), true);
            long headingHits = queryTerms.stream().filter(heading::contains).count();
            long textHits = queryTerms.stream().filter(term -> heading.contains(term) || body.contains(term)).count();
            double coverage = (0.45 * textHits + 0.15 * headingHits) / queryTerms.size();
            double fusedRankScore = 0.40 / (1 + rank / 10.0);
            scores.add(coverage + fusedRankScore);
        }
        return Response.from(scores);
    }

    private static Set<String> terms(String text, boolean includeCompoundParts) {
        var matcher = TERMS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        Set<String> terms = new HashSet<>();
        while (matcher.find()) {
            String term = matcher.group();
            if (Character.UnicodeScript.of(term.codePointAt(0)) != Character.UnicodeScript.HAN) {
                terms.add(term);
                if (includeCompoundParts) {
                    Collections.addAll(terms, COMPOUND_SEPARATOR.split(term));
                }
                continue;
            }
            int[] characters = term.codePoints().toArray();
            if (characters.length == 1) {
                terms.add(term);
            }
            for (int i = 0; i < characters.length - 1; i++) {
                terms.add(new String(characters, i, 2));
            }
        }
        return terms;
    }
}
