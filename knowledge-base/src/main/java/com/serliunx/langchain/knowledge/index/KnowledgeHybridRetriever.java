package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse.Trace;
import com.serliunx.langchain.knowledge.dto.ModelDirectory.Intelligence;
import com.serliunx.langchain.knowledge.service.KnowledgeModelService;
import java.util.Comparator;
import java.util.LinkedHashSet;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse.Diagnostic;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchRuleMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeSearchRuleEntity;
import org.springframework.beans.factory.annotation.Value;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper.Neighbour;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.serliunx.langchain.knowledge.index.KnowledgeSearchScoringModel.CHUNK_ID;
import static com.serliunx.langchain.knowledge.index.KnowledgeSearchScoringModel.HEADING_PATH;
import static com.serliunx.langchain.knowledge.index.KnowledgeSearchScoringModel.weight;

/**
 * 通过 LangChain4j 融合并重排标题、正文关键词和向量召回结果，保留完整标题命中的优先级。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Component
public class KnowledgeHybridRetriever {

    private static final int MIN_CANDIDATES_PER_RETRIEVER = 30;
    private static final int CANDIDATES_PER_RESULT = 3;
    private static final int DUPLICATE_WINDOW_CHARACTERS = 5;
    private static final double DUPLICATE_SIMILARITY = 0.85;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private final KnowledgeSearchMapper mapper;
    private final KnowledgeEmbeddingClient embeddingClient;

    private final KnowledgeModelService models;

    private final KnowledgeSearchRuleMapper rules;
    private final Set<Integer> hnsw;

    KnowledgeHybridRetriever(KnowledgeSearchMapper mapper, KnowledgeEmbeddingClient embeddingClient, KnowledgeModelService models,
                             KnowledgeSearchRuleMapper rules,
                             @Value("${jarvis.knowledge.search.hnsw-dimensions:}") Set<Integer> hnsw) {
        this.rules=rules;
        this.hnsw=hnsw;
        this.models=models;
        this.mapper = mapper;
        this.embeddingClient = embeddingClient;
    }

    /**
     * 表示可共享同一问题向量和召回范围的索引配置。
     *
     * @param profile 向量模型配置
     * @param inputVersion 向量模型输入版本
     * @param strategy 当前检索策略
     * @param filters 当前筛选条件
     */
    public record SearchScope(EmbeddingProfile profile, int inputVersion, KnowledgeSearchStrategy strategy,
                              KnowledgeSearchFilters filters) {
    }

    /**
     * 通过标题、正文关键词和向量扩大候选范围，融合、重排并去除同章节的重复切片。
     *
     * @param ownerAccountId 当前认证账号标识
     * @param scopes 按向量模型和输入版本归组的目标知识库
     * @param question 用于检索的问题
     * @param topK 最多返回的结果数
     * @param vectorSchema 从数据库取得的 pgvector 扩展模式
     * @param diagnostics 待填充的通道统计
     * @param trace 同步记录改写、融合、重排和上下文阶段
     * @return 去重后按检索相关性排序的切片
     * @throws KnowledgeEmbeddingException 向量模型服务不可用或响应异常时抛出
     */
    public List<KnowledgeSearchMatch> retrieve(UUID ownerAccountId, Map<SearchScope, List<UUID>> scopes,
                                               String question, int topK,
                                               String vectorSchema, List<Diagnostic> diagnostics, List<Trace> trace) {
        if (scopes.isEmpty()) return List.of();
        var expression=ExactSearchExpression.parse(question);
        String queryText=expression==null?question:expression.query();
        Query query = Query.from(queryText);
        Map<EmbeddingProfile, Map<String, float[]>> embeddings = new HashMap<>();
        Map<UUID, KnowledgeSearchMatch> sources = new HashMap<>();
        Map<UUID, KnowledgeSearchStrategy> strategies = new HashMap<>();
        Map<UUID, Map<String, Integer>> positions = new HashMap<>();
        Collection<List<Content>> rankings = new ArrayList<>();
        int candidateLimit = Math.max(MIN_CANDIDATES_PER_RETRIEVER, topK * CANDIDATES_PER_RESULT);
        Map<UUID,Intelligence> configs = new LinkedHashMap<>();
        scopes.values().stream().flatMap(Collection::stream).distinct().forEach(id -> configs.put(id,models.settings(id)));
        var allIds=List.copyOf(configs.keySet());
        var byLibrary=rules.enabled(ownerAccountId,allIds).stream()
                .collect(Collectors.groupingBy(KnowledgeSearchRuleEntity::getKnowledgeBaseId));
        Map<UUID,SearchIntervention> tuning=new LinkedHashMap<>();
        allIds.forEach(id->tuning.put(id,SearchIntervention.resolve(byLibrary.get(id),queryText,expression!=null)));
        if(expression!=null) trace.add(new Trace(allIds,"EXACT","精确短语与布尔表达式",expression.getValues().size(),0,List.of()));
        record Partition(String rewrite,SearchIntervention rules) {}
        Map<List<UUID>,List<String>> expansions = new HashMap<>();
        for (var entry : scopes.entrySet()) {
            var partitions = entry.getValue().stream().collect(Collectors.groupingBy(id -> {
                var config=configs.get(id);
                String rewrite=!config.rewrite() ? "disabled" : Objects.toString(config.chatModelId(),"local");
                return new Partition(rewrite,tuning.get(id));
            }, LinkedHashMap::new,Collectors.toList()));
            for (var ids:partitions.values()) {
                var config=configs.get(ids.getFirst());
                var ruleset=tuning.get(ids.getFirst());
                List<String> questions=expansions.computeIfAbsent(ids,ignored -> {
                    if (expression!=null) return List.of(queryText);
                    var list=new LinkedHashSet<>(queries(config,queryText,ids,trace));
                    if(!ruleset.expansions().isEmpty()) {
                        list.addAll(ruleset.expansions());
                        trace.add(new Trace(ids,"SYNONYM","知识库词典",ruleset.expansions().size(),0,ruleset.expansions()));
                    }
                    if(!ruleset.hidden().isEmpty()) trace.add(new Trace(ids,"HIDE","屏蔽规则已应用",0,0,List.of()));
                    return List.copyOf(list);
                });
                for (String variant:questions) {
                    recall(ownerAccountId,ids,entry.getKey(),variant,candidateLimit,vectorSchema,strategies,embeddings,
                            sources,positions,rankings,diagnostics,expression,ruleset,variant.equals(queryText));
                }
            }
        }
        if (sources.isEmpty()) return List.of();
        long started = System.nanoTime();
        var model = new KnowledgeSearchScoringModel(sources, strategies, positions);
        var aggregator = new ReRankingContentAggregator(model);
        List<KnowledgeSearchMatch> ranked = aggregator.aggregate(Map.of(query, rankings)).stream()
                .map(content -> content.textSegment().metadata().getUUID(CHUNK_ID))
                .distinct()
                .map(id -> sources.get(id).ranked(model.score(id), positions.get(id), List.of()).explain(model.details(id)))
                .toList();
        var ids=List.copyOf(configs.keySet());
        trace.add(new Trace(ids,"FUSION","LangChain4j",ranked.size(),elapsedMs(started),List.of()));
        started = System.nanoTime();
        var scored = rerank(configs,ranked,queryText,candidateLimit,tuning);
        var adjusted=SearchIntervention.apply(scored,tuning);
        var selected = selectDistinct(adjusted, topK, strategies,trace,ids);
        String ranking=configs.values().stream().anyMatch(it->it.rerankModelId()!=null) ? "模型重排" : "本地评分";
        trace.add(new Trace(ids,"RERANK",ranking,selected.size(),elapsedMs(started),List.of()));
        started = System.nanoTime();
        var result = expandContext(ownerAccountId, selected, strategies,configs);
        int contexts=result.stream().mapToInt(hit->hit.context().size()).sum();
        trace.add(new Trace(ids,"CONTEXT","上下文扩展",contexts,elapsedMs(started),List.of()));
        return result;
    }

    private List<String> queries(Intelligence cfg, String original, List<UUID> ids,List<Trace> trace) {
        if (!cfg.rewrite()) return List.of(original);
        long start=System.nanoTime();
        var values=new LinkedHashSet<String>();
        values.add(original);
        if (cfg.chatModelId()==null) values.addAll(localQueries(original));
        else values.addAll(models.expand(cfg.chatModelId(),original));
        var result=List.copyOf(values);
        trace.add(new Trace(ids,"REWRITE",cfg.chatModelId()==null?"术语与分句规则":"模型改写",result.size()-1,
                elapsedMs(start),result.subList(1,result.size())));
        return result;
    }

    static List<String> localQueries(String text) {
        var terms=Map.ofEntries(Map.entry("PVE","Proxmox VE"),Map.entry("LLM","大语言模型"),Map.entry("RAG","检索增强生成"),
                Map.entry("API","接口"),Map.entry("K8S","Kubernetes"),Map.entry("GPU","显卡"),
                Map.entry("SSD","固态硬盘"),Map.entry("CPU","处理器"),Map.entry("NAS","网络存储"),
                Map.entry("PGSQL","PostgreSQL"),Map.entry("VM","虚拟机"),Map.entry("OCR","文字识别"));
        var parts=text.split("[？！?！；;。]|以及|并且|同时|另外|还有");
        var result=new LinkedHashSet<String>();
        if (parts.length>1) for (var piece : parts) {
            String candidate=piece.strip();
            if (candidate.length()>=2 && candidate.length()<=500 && !text.equals(candidate)) result.add(candidate);
        }
        var expanded=Pattern.compile("(?i)(?<![a-z0-9_])[a-z][a-z0-9]+(?![a-z0-9_])").matcher(text)
                .replaceAll(m->terms.getOrDefault(m.group().toUpperCase(java.util.Locale.ROOT),m.group()));
        if (!text.equals(expanded) && expanded.length()<=500) result.add(expanded);
        return result.stream().limit(3).toList();
    }

    private List<KnowledgeSearchMatch> rerank(Map<UUID,Intelligence> settings, List<KnowledgeSearchMatch> ranked,
                                               String query,int limit,Map<UUID,SearchIntervention> tuning) {
        var selected = new ArrayList<KnowledgeSearchMatch>();
        var groups = new LinkedHashMap<UUID,List<KnowledgeSearchMatch>>();
        for (var hit:ranked) {
            UUID id=settings.get(hit.knowledgeBaseId()).rerankModelId();
            if (id==null) selected.add(hit);
            else {
                var list=groups.computeIfAbsent(id,k->new ArrayList<>());
                if (list.size()<limit || tuning.get(hit.knowledgeBaseId()).actions().get(hit.documentId())
                        ==com.serliunx.langchain.knowledge.dto.RetrievalTuning.Kind.PIN) list.add(hit);
            }
        }
        if (groups.isEmpty()) return ranked; // 本地评分已按最终顺序排列。
        for (var entry:groups.entrySet()) {
            var candidates=entry.getValue();
            for (int i=0;i<candidates.size();i+=8) {
                var batch=candidates.subList(i,Math.min(candidates.size(),i+8));
                var documents=batch.stream().map(hit->{
                    String full=Objects.toString(hit.headingPath(),"")+"\n"+hit.content();
                    return full.substring(0,full.offsetByCodePoints(0,Math.min(full.codePointCount(0,full.length()),900)));
                }).toList();
                var scores=models.rerank(entry.getKey(),query,documents);
                for (int j=0;j<batch.size();j++) {
                    var hit=batch.get(j);
                    double score=0.8*scores.get(j)+0.2*hit.score();
                    selected.add(hit.ranked(score,hit.ranks(),List.of()).explain(hit.scoreDetails().reranked(scores.get(j))));
                }
            }
        }
        selected.sort(Comparator.comparingDouble(KnowledgeSearchMatch::score).reversed());
        return selected;
    }

    private void recall(UUID ownerAccountId,List<UUID> ids,SearchScope scope,String variant,int candidateLimit,
                        String vectorSchema,Map<UUID,KnowledgeSearchStrategy> strategies,
                        Map<EmbeddingProfile, Map<String, float[]>> embeddings, Map<UUID,KnowledgeSearchMatch> sources,
                        Map<UUID,Map<String,Integer>> positions,Collection<List<Content>> rankings,List<Diagnostic> diagnostics,
                        ExactSearchExpression expression, SearchIntervention ruleset,boolean original) {
            var query=Query.from(variant);
            var profile = scope.profile();
            var strategy = scope.strategy();
            ids.forEach(id -> strategies.put(id, strategy));
            long before = System.nanoTime();
            String input = KnowledgeEmbeddingInput.query(scope.inputVersion(), profile.model(), query.text());
            var vectors = embeddings.computeIfAbsent(profile, key -> new HashMap<>());
            boolean generate = weight(strategy, Recall.VECTOR) > 0 && !vectors.containsKey(input);
            float[] embedding = weight(strategy, Recall.VECTOR) == 0 ? null
                    : vectors.computeIfAbsent(input, key -> embeddingClient.question(profile, key));
            double embeddingMs = generate ? elapsedMs(before) : 0;
            for (Recall recall : Recall.values()) {
                if (weight(strategy, recall) == 0) continue;
                long started = System.nanoTime();
                ContentRetriever retriever = text -> {
                    var filters=scope.filters();
                    boolean approximate=recall==Recall.VECTOR && hnsw.contains(profile.dimensions()) && expression==null;
                    var matches=mapper.findMatches(ownerAccountId,ids,profile.provider(),profile.model(),profile.dimensions(),
                            scope.inputVersion(),embedding,candidateLimit,vectorSchema,text.text(),recall,filters,expression,
                            ruleset.hidden(),approximate);
                    if (approximate && matches.size()<candidateLimit) {
                        // 近似查询先截取邻居再过滤。高选择性或小库场景回退完整扫描。
                        matches=mapper.findMatches(ownerAccountId,ids,profile.provider(),profile.model(),profile.dimensions(),
                                scope.inputVersion(),embedding,candidateLimit,vectorSchema,text.text(),recall,filters,expression,
                                ruleset.hidden(),false);
                    }
                    if (original && !ruleset.actions().isEmpty()) {
                        matches=new ArrayList<>(matches);
                        for (UUID pin:ruleset.pins(filters)) {
                            if (matches.stream().anyMatch(m->m.documentId().equals(pin))) continue;
                            var scoped=new KnowledgeSearchFilters(List.of(pin),filters.tags(),filters.formats(),filters.from(),
                                    filters.to(),filters.metadata());
                            var extra=mapper.findMatches(ownerAccountId,ids,profile.provider(),profile.model(),profile.dimensions(),
                                    scope.inputVersion(),embedding,1,vectorSchema,text.text(),recall,scoped,expression,
                                    ruleset.hidden(),false);
                            matches.addAll(extra);
                        }
                    }
                    return asContents(matches,sources,positions,recall);
                };
                var contents = retriever.retrieve(query);
                rankings.add(contents);
                diagnostics.add(new Diagnostic(ids, profile.model(), scope.inputVersion(), recall.name(),
                        contents.size(), elapsedMs(started), recall == Recall.VECTOR ? embeddingMs : 0));
            }
    }

    private static double elapsedMs(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    private static List<Content> asContents(List<KnowledgeSearchMatch> matches, Map<UUID, KnowledgeSearchMatch> sources,
                                             Map<UUID, Map<String, Integer>> positions, Recall channel) {
        List<Content> contents = new ArrayList<>();
        for (var match : matches) {
            UUID id = match.chunkId();
            sources.putIfAbsent(id, match);
            positions.computeIfAbsent(id, key -> new LinkedHashMap<>()).merge(channel.name(), contents.size() + 1,Math::min);
            Metadata metadata = new Metadata().put(CHUNK_ID, id)
                    .put(HEADING_PATH, Objects.toString(match.headingPath(), ""));
            contents.add(Content.from(TextSegment.from(match.content(), metadata)));
        }
        return contents;
    }

    private static List<KnowledgeSearchMatch> selectDistinct(List<KnowledgeSearchMatch> ranked, int topK,
                                                             Map<UUID, KnowledgeSearchStrategy> strategies, List<Trace> trace, List<UUID> ids) {
        int below=0,duplicates=0,exceeded=0;
        List<KnowledgeSearchMatch> results = new ArrayList<>(topK);
        Map<UUID, String> normalizedText = new HashMap<>();
        Map<UUID, Set<String>> windows = new HashMap<>();
        Map<UUID, Integer> counts = new HashMap<>();
        for (KnowledgeSearchMatch candidate : ranked) {
            var strategy = strategies.get(candidate.knowledgeBaseId());
            if (candidate.score() < strategy.minScore()) { below++; continue; }
            if (results.size()==topK || counts.getOrDefault(candidate.knowledgeBaseId(), 0) >= strategy.topK()) {
                exceeded++;
                continue;
            }
            if (strategy.deduplicate() && results.stream()
                    .anyMatch(selected -> isDuplicate(candidate, selected, normalizedText, windows))) {
                duplicates++;
                continue;
            }
            counts.merge(candidate.knowledgeBaseId(), 1, Integer::sum);
            results.add(candidate);
        }
        if(below>0) trace.add(new Trace(ids,"BELOW","低于最低综合分",below,0,List.of()));
        if(duplicates>0) trace.add(new Trace(ids,"DUPLICATE","重复切片",duplicates,0,List.of()));
        if(exceeded>0) trace.add(new Trace(ids,"LIMIT","超过知识库或全局条数",exceeded,0,List.of()));
        return List.copyOf(results);
    }

    private List<KnowledgeSearchMatch> expandContext(UUID owner, List<KnowledgeSearchMatch> hits,
                                                      Map<UUID, KnowledgeSearchStrategy> strategies, Map<UUID,Intelligence> configs) {
        var ids = hits.stream().filter(hit -> strategies.get(hit.knowledgeBaseId()).contextWindow() > 0
                        || configs.get(hit.knowledgeBaseId()).parentChildren()>0)
                .map(KnowledgeSearchMatch::chunkId).toList();
        if (ids.isEmpty()) return hits;
        int radius = strategies.values().stream().mapToInt(KnowledgeSearchStrategy::contextWindow).max().orElseThrow();
        radius = Math.max(radius,configs.values().stream().mapToInt(Intelligence::parentChildren).max().orElse(0)-1);
        var neighbours = mapper.context(owner, ids, radius).stream().collect(Collectors.groupingBy(Neighbour::hitId));
        return hits.stream().map(hit -> {
            int window = strategies.get(hit.knowledgeBaseId()).contextWindow();
            int width=configs.get(hit.knowledgeBaseId()).parentChildren();
            var context = neighbours.getOrDefault(hit.chunkId(), List.of()).stream()
                    .filter(n -> Math.abs(n.index() - hit.chunkIndex()) <= window
                            || (width>0 && hit.chunkIndex()/width==n.index()/width
                            && Objects.equals(hit.headingPath(),n.heading())))
                    .map(n -> new KnowledgeSearchMatch.ContextChunk(n.id(), n.index(), n.content(), n.heading())).toList();
            return hit.ranked(hit.score(), hit.ranks(), context);
        }).toList();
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
