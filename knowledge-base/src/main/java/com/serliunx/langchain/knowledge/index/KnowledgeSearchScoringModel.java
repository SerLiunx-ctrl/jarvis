package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch.ScoreDetails;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy.Mode;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy.RerankModel;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper.Recall;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.scoring.ScoringModel;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

    static final String CHUNK_ID = "chunkId";
    private final Map<UUID, KnowledgeSearchMatch> matches;
    private final Map<UUID, KnowledgeSearchStrategy> strategies;
    private final Map<UUID, Map<String, Integer>> positions;
    private final Map<UUID, Double> scores = new HashMap<>();
    private final Map<UUID, ScoreDetails> contributions = new HashMap<>();

    ScoreDetails details(UUID id) {
        return contributions.get(id);
    }

    KnowledgeSearchScoringModel(Map<UUID, KnowledgeSearchMatch> matches, Map<UUID, KnowledgeSearchStrategy> strategies,
                                Map<UUID, Map<String, Integer>> positions) {
        this.matches = matches;
        this.strategies = strategies;
        this.positions = positions;
    }

    double score(UUID id) {
        return scores.get(id);
    }

    static double weight(KnowledgeSearchStrategy s, Recall channel) {
        return switch (channel) {
            case VECTOR -> s.mode() == Mode.KEYWORD ? 0 : s.vectorWeight();
            case BODY -> s.mode() == Mode.VECTOR ? 0 : s.keywordWeight();
            case TITLE -> s.mode() == Mode.VECTOR ? 0 : s.titleWeight();
        };
    }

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
        List<Double> ranked = new ArrayList<>(segments.size());
        for (var segment : segments) {
            UUID id = segment.metadata().getUUID(CHUNK_ID);
            var match = matches.get(id);
            var strategy = strategies.get(match.knowledgeBaseId());
            var ranks = positions.get(id);
            double total = 0;
            double rrf = 0;
            for (var channel : Recall.values()) {
                double channelWeight = weight(strategy, channel);
                total += channelWeight;
                var position = ranks.get(channel.name());
                if (position != null) rrf += channelWeight * 11 / (10 + position);
            }
            double rank=rrf/total,vector=0,keyword=0,title=0,bonus=0;
            if (strategy.rerankModel() == RerankModel.LOCAL) {
                double semantic = (1 + Math.clamp(match.similarity(), -1d, 1d)) / 2;
                double factor=0.6/total;
                rank*=0.4;
                vector=factor*weight(strategy, Recall.VECTOR)*semantic;
                if (strategy.mode() != Mode.VECTOR && !queryTerms.isEmpty()) {
                    Set<String> heading = terms(segment.metadata().getString(HEADING_PATH), true);
                    Set<String> body = terms(segment.text(), true);
                    title=factor*weight(strategy, Recall.TITLE)
                            * queryTerms.stream().filter(heading::contains).count() / queryTerms.size();
                    keyword=factor*weight(strategy, Recall.BODY)
                            * queryTerms.stream().filter(body::contains).count() / queryTerms.size();
                }
                // 默认等权时完整标题优先。调整标题权重后按实际配置参与竞争。
                if (ranks.containsKey(Recall.TITLE.name()) && strategy.titleWeight() >= weight(strategy, Recall.VECTOR)
                        && strategy.titleWeight() >= weight(strategy, Recall.BODY)) {
                    bonus=0.9;
                    vector*=0.1;
                    keyword*=0.1;
                    title*=0.1;
                    rank*=0.1;
                } else if (weight(strategy, Recall.TITLE) > 0) {
                    vector*=0.9;
                    keyword*=0.9;
                    title*=0.9;
                    rank*=0.9;
                }
            }
            double score = Math.clamp(vector+keyword+title+rank+bonus, 0d, 1d);
            contributions.put(id,new ScoreDetails(vector,keyword,title,rank,bonus,0,0,null));
            scores.put(id, score);
            ranked.add(score);
        }
        return Response.from(ranked);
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
