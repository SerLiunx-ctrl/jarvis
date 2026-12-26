package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Hit;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Outcome;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Plan;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Report;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Result;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Run;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Sample;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchSettings;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchLabMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchLabMapper.Dataset;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchLabService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 在账号范围内保存评测数据，按真实检索结果统计多组指标并读取图谱证据。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
public class KnowledgeSearchLabServiceImpl implements KnowledgeSearchLabService {

    private final KnowledgeBaseService libraries;
    private final KnowledgeSearchService search;
    private final KnowledgeSearchLabMapper mapper;
    private final ObjectMapper json;

    KnowledgeSearchLabServiceImpl(KnowledgeBaseService libraries, KnowledgeSearchService search,
                                  KnowledgeSearchLabMapper mapper, ObjectMapper json) {
        this.libraries = libraries;
        this.search = search;
        this.mapper = mapper;
        this.json = json;
    }

    /**
     * 分页读取当前账号的评测集。
     *
     * {@inheritDoc}
     */
    @Override
    public PageResult<KnowledgeSearchEvaluation> list(UUID owner, PageQuery page) {
        var records = mapper.datasets(owner, null, page.size(), offset(page)).stream().map(this::dataset).toList();
        return new PageResult<>(records, page.page(), page.size(), mapper.count(owner));
    }

    /**
     * 校验来源及输入，新增或替换评测问题。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional
    public KnowledgeSearchEvaluation save(UUID owner, KnowledgeSearchEvaluation input) {
        String name = text(input.name(), 100, "评测集名称");
        if (input.samples() == null || input.samples().isEmpty() || input.samples().size() > 100) {
            throw invalid("每个评测集须包含 1 至 100 道题");
        }
        var samples = new ArrayList<Sample>();
        for (var item : input.samples()) {
            if (item == null) throw invalid("评测问题不能为空");
            String question = text(item.question(), KnowledgeSearchService.MAX_QUESTION_LENGTH, "评测问题");
            var docs = targets(item.documentIds());
            var chunks = targets(item.chunkIds());
            if (docs.isEmpty() && chunks.isEmpty()) throw invalid("每道题至少需要一个预期文档或切片");
            samples.add(new Sample(question, docs, chunks));
        }
        checkTargets(owner, samples.stream().flatMap(s -> s.documentIds().stream()).distinct().toList(), false);
        checkTargets(owner, samples.stream().flatMap(s -> s.chunkIds().stream()).distinct().toList(), true);
        UUID id = input.evaluationId();
        String data = json.writeValueAsString(samples);
        if (id == null) {
            id = UUID.randomUUID();
            mapper.create(owner, id, name, data);
        } else if (mapper.update(owner, id, name, data) == 0) {
            throw missing();
        }
        return get(owner, id);
    }

    private static List<UUID> targets(List<UUID> ids) {
        if (ids == null) return List.of();
        if (ids.size() > 100 || ids.stream().anyMatch(Objects::isNull)) throw invalid("预期标识无效或超过 100 项");
        return ids.stream().distinct().toList();
    }

    private void checkTargets(UUID owner, List<UUID> ids, boolean chunks) {
        if (!ids.isEmpty() && mapper.countTargets(owner, ids, chunks) != ids.size()) {
            throw invalid("预期文档或切片不存在");
        }
    }

    private KnowledgeSearchEvaluation get(UUID owner, UUID id) {
        if (id == null) throw invalid("评测集标识不能为空");
        return mapper.datasets(owner, id, 1, 0).stream().findFirst().map(this::dataset).orElseThrow(
                KnowledgeSearchLabServiceImpl::missing);
    }

    private KnowledgeSearchEvaluation dataset(Dataset row) {
        return new KnowledgeSearchEvaluation(row.id(), row.name(), List.of(json.readValue(row.samples(), Sample[].class)),
                row.updatedAt());
    }

    /**
     * 删除评测集，历史报告由数据库级联清理。
     *
     * {@inheritDoc}
     */
    @Override
    public void delete(UUID owner, UUID id) {
        if (mapper.remove(owner, id) == 0) throw missing();
    }

    /**
     * 先校验所有方案权限，再逐题执行并保存报告。
     *
     * {@inheritDoc}
     */
    @Override
    public Report run(UUID owner, Run run) {
        return runChecked(owner,run,()->{});
    }

    /** 复用线上评测管线，逐题调用后台任务保护回调，失去授权或任务权时立即终止。 */
    @Override
    public Report runChecked(UUID owner, Run run, Runnable guard) {
        var dataset = get(owner, run.evaluationId());
        if (run.plans() == null || run.plans().isEmpty() || run.plans().size() > 4) throw invalid("请选择 1 至 4 组检索方案");
        for (var plan : run.plans()) {
            if (plan == null || plan.knowledgeBaseIds() == null || plan.knowledgeBaseIds().stream().anyMatch(Objects::isNull)) {
                throw invalid("评测方案缺少知识库标识");
            }
            text(plan.name(), 100, "方案名称");
            libraries.findAll(owner, plan.knowledgeBaseIds());
        }
        var results = new ArrayList<Result>();
        for (var plan : run.plans()) {
            var settings = plan.knowledgeBaseIds().stream().distinct().map(id -> search.settings(owner, id))
                    .map(value -> new KnowledgeSearchSettings(value.knowledgeBaseId(),
                            value.strategy().resolve(plan.strategy(), null), value.filters().resolve(plan.filters()))).toList();
            var outcomes = dataset.samples().stream().map(sample -> {
                guard.run();
                return evaluate(owner, plan, sample);
            }).toList();
            results.add(summarize(plan, settings, outcomes));
        }
        guard.run();
        var report = new Report(UUID.randomUUID(), dataset.evaluationId(), OffsetDateTime.now(), results);
        if (mapper.saveRun(owner, dataset.evaluationId(), report.runId(), json.writeValueAsString(report)) == 0) throw missing();
        return report;
    }

    private Outcome evaluate(UUID owner, Plan plan, Sample sample) {
        var response = search.evaluate(owner, new KnowledgeSearchRequest(null, plan.knowledgeBaseIds(), sample.question(),
                null, plan.strategy(), plan.filters()));
        var expectedDocs = new HashSet<>(sample.documentIds());
        var expectedChunks = new HashSet<>(sample.chunkIds());
        int total = expectedDocs.size() + expectedChunks.size();
        var hits = new ArrayList<Hit>();
        Integer first = null;
        for (var match : response.records()) {
            boolean expected = sample.documentIds().contains(match.documentId()) || sample.chunkIds().contains(match.chunkId());
            if (expected && first == null) first = hits.size() + 1;
            expectedDocs.remove(match.documentId());
            expectedChunks.remove(match.chunkId());
            hits.add(new Hit(match.knowledgeBaseId(), match.documentId(), match.fileName(), match.chunkId(),
                    match.chunkIndex(), expected));
        }
        double recall = (double) (total - expectedDocs.size() - expectedChunks.size()) / total;
        return new Outcome(sample.question(), first, recall, response.elapsedMs(), hits);
    }

    static Result summarize(Plan plan, List<KnowledgeSearchSettings> settings, List<Outcome> outcomes) {
        long[] latencies = outcomes.stream().mapToLong(Outcome::elapsedMs).sorted().toArray();
        double average = outcomes.stream().mapToLong(Outcome::elapsedMs).average().orElseThrow();
        double hitRate = (double) outcomes.stream().filter(o -> o.firstRank() != null).count() / outcomes.size();
        double recall = outcomes.stream().mapToDouble(Outcome::recall).average().orElseThrow();
        double mrr = outcomes.stream().mapToDouble(o -> o.firstRank() == null ? 0d : 1d / o.firstRank()).average().orElseThrow();
        return new Result(plan, settings, hitRate, recall, mrr, average, latencies[Math.ceilDiv(latencies.length * 95, 100) - 1],
                outcomes);
    }

    /**
     * 按时间倒序查询已保存报告。
     *
     * {@inheritDoc}
     */
    @Override
    public PageResult<Report> history(UUID owner, UUID id, PageQuery page) {
        get(owner, id);
        var records = mapper.runs(owner, id, page.size(), offset(page)).stream()
                .map(row -> json.readValue(row, Report.class)).toList();
        return new PageResult<>(records, page.page(), page.size(), mapper.runCount(owner, id));
    }

    /**
     * 按当前知识库向量配置读取可用证据并计算共现。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeGraphResponse graph(UUID owner, UUID id, String term) {
        var library = libraries.find(owner, id);
        String query = term == null || term.isBlank() ? "" : text(term, 80, "图谱关键词");
        var rows = mapper.graph(owner, id, library.embeddingProvider(), library.embeddingModel(),
                library.embeddingDimensions(), query, KnowledgeCooccurrenceGraph.LIMIT + 1);
        return KnowledgeCooccurrenceGraph.build(rows, query);
    }

    private static long offset(PageQuery page) {
        return (long) (page.page() - 1) * page.size();
    }

    private static String text(String value, int limit, String field) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > limit || value.indexOf('\0') >= 0) {
            throw invalid(field + "须为 1 至 " + limit + " 个有效字符");
        }
        return value.strip();
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, CommonApiCode.RESOURCE_NOT_FOUND, "评测集不存在");
    }
}
