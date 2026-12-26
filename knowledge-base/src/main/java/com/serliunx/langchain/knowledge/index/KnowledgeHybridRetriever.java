package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper.Recall;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.aggregator.ReRankingContentAggregator;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.serliunx.langchain.knowledge.index.KnowledgeSearchScoringModel.HEADING_PATH;

/**
 * 通过 LangChain4j 融合并重排标题、正文关键词和向量召回结果，保留完整标题命中的优先级。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Component
public class KnowledgeHybridRetriever {

    private static final String CHUNK_ID = "chunkId";
    private static final int MIN_CANDIDATES_PER_RETRIEVER = 30;
    private static final int CANDIDATES_PER_RESULT = 3;
    private static final int DUPLICATE_WINDOW_CHARACTERS = 5;
    private static final double DUPLICATE_SIMILARITY = 0.85;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private final KnowledgeSearchMapper mapper;
    private final KnowledgeEmbeddingClient embeddingClient;
    private final ReRankingContentAggregator aggregator = new ReRankingContentAggregator(new KnowledgeSearchScoringModel());

    KnowledgeHybridRetriever(KnowledgeSearchMapper mapper, KnowledgeEmbeddingClient embeddingClient) {
        this.mapper = mapper;
        this.embeddingClient = embeddingClient;
    }

    /**
     * 表示可共享同一问题向量和召回范围的索引配置。
     *
     * @param profile 向量模型配置
     * @param inputVersion 向量模型输入版本
     */
    public record SearchScope(EmbeddingProfile profile, int inputVersion) {
    }

    /**
     * 通过标题、正文关键词和向量扩大候选范围，融合、重排并去除同章节的重复切片。
     *
     * @param ownerAccountId 当前认证账号标识
     * @param scopes 按向量模型和输入版本归组的目标知识库
     * @param question 用于检索的问题
     * @param topK 最多返回的结果数
     * @param vectorSchema 从数据库取得的 pgvector 扩展模式
     * @return 去重后按检索相关性排序的切片
     * @throws KnowledgeEmbeddingException 向量模型服务不可用或响应异常时抛出
     */
    public List<KnowledgeSearchMatch> retrieve(UUID ownerAccountId, Map<SearchScope, List<UUID>> scopes,
                                               String question, int topK,
                                               String vectorSchema) {
        Query query = Query.from(question);
        Map<EmbeddingProfile, Map<String, float[]>> embeddings = new HashMap<>();
        Map<UUID, KnowledgeSearchMatch> sources = new HashMap<>();
        Set<UUID> titleMatches = new HashSet<>();
        Collection<List<Content>> rankings = new ArrayList<>();
        int candidateLimit = Math.max(MIN_CANDIDATES_PER_RETRIEVER, topK * CANDIDATES_PER_RESULT);
        for (var entry : scopes.entrySet()) {
            var profile = entry.getKey().profile();
            int version = entry.getKey().inputVersion();
            String input = KnowledgeEmbeddingInput.query(version, profile.model(), query.text());
            float[] embedding = embeddings.computeIfAbsent(profile, key -> new HashMap<>())
                    .computeIfAbsent(input, key -> embeddingClient.embed(profile, List.of(key)).getFirst());
            for (Recall recall : Recall.values()) {
                ContentRetriever retriever = text -> asContents(mapper.findMatches(ownerAccountId, entry.getValue(),
                        profile.provider(), profile.model(), profile.dimensions(), version, embedding, candidateLimit,
                        vectorSchema, text.text(), recall), sources, recall == Recall.TITLE ? titleMatches : null);
                rankings.add(retriever.retrieve(query));
            }
        }
        List<KnowledgeSearchMatch> ranked = aggregator.aggregate(Map.of(query, rankings)).stream()
                .map(content -> content.textSegment().metadata().getUUID(CHUNK_ID))
                .distinct()
                .sorted(Comparator.comparing(id -> !titleMatches.contains(id)))
                .map(sources::get)
                .toList();
        return selectDistinct(ranked, topK);
    }

    private static List<Content> asContents(List<KnowledgeSearchMatch> matches, Map<UUID, KnowledgeSearchMatch> sources,
                                             Set<UUID> titleMatches) {
        return matches.stream().map(match -> {
            UUID id = match.chunkId();
            sources.putIfAbsent(id, match);
            if (titleMatches != null) {
                titleMatches.add(id);
            }
            Metadata metadata = new Metadata().put(CHUNK_ID, id)
                    .put(HEADING_PATH, Objects.toString(match.headingPath(), ""));
            return Content.from(TextSegment.from(match.content(), metadata));
        }).toList();
    }

    private static List<KnowledgeSearchMatch> selectDistinct(List<KnowledgeSearchMatch> ranked, int topK) {
        List<KnowledgeSearchMatch> results = new ArrayList<>(topK);
        Map<UUID, String> normalizedText = new HashMap<>();
        Map<UUID, Set<String>> windows = new HashMap<>();
        for (KnowledgeSearchMatch candidate : ranked) {
            if (results.stream().anyMatch(selected -> isDuplicate(candidate, selected, normalizedText, windows))) {
                continue;
            }
            results.add(candidate);
            if (results.size() == topK) {
                break;
            }
        }
        return List.copyOf(results);
    }

    private static boolean isDuplicate(KnowledgeSearchMatch first, KnowledgeSearchMatch second,
                                       Map<UUID, String> normalizedText, Map<UUID, Set<String>> windows) {
        if (!first.documentId().equals(second.documentId())
                || !Objects.equals(first.headingPath(), second.headingPath())
                || !Objects.equals(first.pageNumber(), second.pageNumber())
                || !Objects.equals(first.cellRange(), second.cellRange())) {
            return false;
        }
        String left = normalizedText.computeIfAbsent(first.chunkId(), id -> normalizeWhitespace(first.content()));
        String right = normalizedText.computeIfAbsent(second.chunkId(), id -> normalizeWhitespace(second.content()));
        if (left.equals(right)) {
            return true;
        }
        if (Math.abs((long) first.chunkIndex() - second.chunkIndex()) != 1) {
            return false;
        }

        Set<String> leftWindows = windows.computeIfAbsent(first.chunkId(), id -> characterWindows(left));
        Set<String> rightWindows = windows.computeIfAbsent(second.chunkId(), id -> characterWindows(right));
        long shared = leftWindows.stream().filter(rightWindows::contains).count();
        return shared >= DUPLICATE_SIMILARITY * (leftWindows.size() + rightWindows.size() - shared);
    }

    private static String normalizeWhitespace(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").strip();
    }

    private static Set<String> characterWindows(String text) {
        int[] characters = text.codePoints().toArray();
        if (characters.length < DUPLICATE_WINDOW_CHARACTERS) {
            return Set.of(text);
        }
        Set<String> windows = new HashSet<>();
        for (int i = 0; i <= characters.length - DUPLICATE_WINDOW_CHARACTERS; i++) {
            windows.add(new String(characters, i, DUPLICATE_WINDOW_CHARACTERS));
        }
        return windows;
    }
}
