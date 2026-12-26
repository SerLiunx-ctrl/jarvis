package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse.Evidence;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse.Node;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Outcome;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy.Mode;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy.RerankModel;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * 验证检索策略逐级继承、不可用通道校验和评测统计边界。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class KnowledgeSearchLabServiceTest {

    @Test
    void usesPerFieldOverridesOnTopOfExternalConfiguration() {
        var binder = new Binder(new MapConfigurationPropertySource(Map.of(
                "jarvis.knowledge.search.mode", "KEYWORD",
                "jarvis.knowledge.search.top-k", "8",
                "jarvis.knowledge.search.title-weight", "0.5",
                "jarvis.knowledge.search.context-window", "3",
                "jarvis.knowledge.search.rerank-model", "RRF")));
        var global = KnowledgeSearchStrategy.DEFAULT.resolve(
                binder.bind("jarvis.knowledge.search", KnowledgeSearchStrategy.class).get(), null);
        var library = new KnowledgeSearchStrategy(null, 4, 0.35, null, null, null, null, 2, false);
        var request = new KnowledgeSearchStrategy(Mode.VECTOR, null, null, null, null, null, null, 0, null);
        var merged = global.resolve(library, null).resolve(request, 7);
        assertThat(global.mode()).isEqualTo(Mode.KEYWORD);
        assertThat(global.topK()).isEqualTo(8);
        assertThat(merged).isEqualTo(new KnowledgeSearchStrategy(Mode.VECTOR, 7, 0.35, 1d, 1d, 0.5,
                RerankModel.RRF, 0, false));
        assertThatThrownBy(() -> global.resolve(new KnowledgeSearchStrategy(null, null, null, null,
                0d, 0d, null, null, null), null)).isInstanceOf(ApiException.class);
    }

    @Test
    void splitsJoinedChineseKeywordsAndCountsEachChunkOnlyOnce() {
        var source = new Evidence(UUID.randomUUID(), "部署.md", UUID.randomUUID(), 1,
                "缓存失效与版本更新", "Redis 和 PostgreSQL 的缓存失效，Redis 服务检查。");
        var graph = KnowledgeCooccurrenceGraph.build(List.of(source), "Redis");
        assertThat(graph.nodes()).extracting(Node::term)
                .contains("缓存失效", "版本更新", "redis", "postgresql")
                .doesNotContain("效与", "与版", "和缓");
        assertThat(graph.nodes()).allMatch(node -> node.count() == 1);
        assertThat(graph.edges()).anyMatch(edge -> edge.source().equals("postgresql") && edge.target().equals("redis")
                && edge.count() == 1 && edge.sources().getFirst().chunkId().equals(source.chunkId()));
    }

    @Test
    void usesPerQuestionRecallAndNearestRankP95() {
        var outcomes = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> new Outcome("问题" + i, i % 2 == 0 ? 2 : null, i % 2 == 0 ? 0.5 : 0, i, List.of())).toList();
        var summary = KnowledgeSearchLabServiceImpl.summarize(null, List.of(), outcomes);
        assertThat(summary.hitAtK()).isCloseTo(0.5, within(1e-8));
        assertThat(summary.recallAtK()).isCloseTo(0.25, within(1e-8));
        assertThat(summary.mrr()).isCloseTo(0.25, within(1e-8));
        assertThat(summary.averageMs()).isCloseTo(10.5, within(1e-8));
        assertThat(summary.p95Ms()).isEqualTo(19);
    }
}
