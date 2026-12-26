package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMetricsResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMetricsResponse.Summary;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMetricsResponse.TrendPoint;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMetricMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMetricMapper.MetricCount;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.CacheUse;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchMetricsService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 校验工作台指标查询范围，按时间桶合并计数和延迟直方图。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Service
public class KnowledgeSearchMetricsServiceImpl implements KnowledgeSearchMetricsService {

    private final KnowledgeSearchMetricMapper mapper;
    private final KnowledgeBaseService libraries;

    KnowledgeSearchMetricsServiceImpl(KnowledgeSearchMetricMapper mapper, KnowledgeBaseService libraries) {
        this.mapper = mapper;
        this.libraries = libraries;
    }

    /**
     * 按账号和请求来源筛选统计，并补齐没有样本的趋势时段。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeSearchMetricsResponse report(UUID ownerAccountId, String range, UUID knowledgeBaseId,
                                                  boolean multiOnly, Source source) {
        int days = switch (range) {
            case "24h" -> 1;
            case "7d" -> 7;
            case "30d" -> 30;
            default -> throw invalid("统计区间须为 24h、7d 或 30d");
        };
        if (multiOnly && knowledgeBaseId != null) {
            throw invalid("单库和多库筛选只能选择一种");
        }
        if (knowledgeBaseId != null) {
            libraries.find(ownerAccountId, knowledgeBaseId);
        }

        String scope = multiOnly ? KnowledgeSearchMetricsRecorder.MULTI_SCOPE
                : knowledgeBaseId == null ? null : knowledgeBaseId.toString();
        OffsetDateTime to = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime from = to.minusDays(days).truncatedTo(ChronoUnit.MINUTES);
        String interval = days == 1 ? "hour" : "day";
        ChronoUnit unit = days == 1 ? ChronoUnit.HOURS : ChronoUnit.DAYS;
        var counts = mapper.report(ownerAccountId, from, to, interval, scope, source == null ? null : source.name());
        var total = new Totals();
        var periods = new HashMap<OffsetDateTime, Totals>();
        for (MetricCount count : counts) {
            total.add(count);
            periods.computeIfAbsent(count.period().withOffsetSameInstant(ZoneOffset.UTC), ignored -> new Totals()).add(count);
        }
        var trend = new ArrayList<TrendPoint>();
        for (var start = from.truncatedTo(unit); start.isBefore(to); start = start.plus(1, unit)) {
            Totals values = periods.get(start);
            trend.add(new TrendPoint(start, values == null ? Totals.EMPTY : values.summary()));
        }
        return new KnowledgeSearchMetricsResponse(from, to, interval, total.summary(), trend);
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    private static final class Totals {
        private static final Summary EMPTY = new Totals().summary();

        private final Map<Long, Long> latencies = new TreeMap<>();
        private final Map<Long, Long> cacheLatencies = new TreeMap<>();
        private final Map<Long, Long> recallLatencies = new TreeMap<>();
        private long requests;
        private long succeeded;
        private long matched;
        private long cacheHits;
        private long cacheLookups;
        private long cacheErrors;
        private long recallRequests;
        private long successfulRecalls;

        private void add(MetricCount count) {
            long amount = count.requestCount();
            requests += amount;
            succeeded += count.succeeded() ? amount : 0;
            matched += count.matched() ? amount : 0;
            latencies.merge(count.latencyCeilingMs(), amount, Long::sum);
            switch (CacheUse.valueOf(count.cacheUse())) {
                case HIT -> {
                    cacheHits += amount;
                    cacheLookups += amount;
                    cacheLatencies.merge(count.latencyCeilingMs(), amount, Long::sum);
                }
                case MISS -> cacheLookups += amount;
                case ERROR -> {
                    cacheLookups += amount;
                    cacheErrors += amount;
                }
                case SKIPPED -> { }
            }
            if (count.recalled()) {
                recallRequests += amount;
                successfulRecalls += count.succeeded() ? amount : 0;
                recallLatencies.merge(count.latencyCeilingMs(), amount, Long::sum);
            }
        }

        private Summary summary() {
            return new Summary(requests, succeeded, matched, rate(matched, succeeded), cacheHits, cacheLookups, cacheErrors,
                    rate(cacheHits, cacheLookups), recallRequests, successfulRecalls, rate(successfulRecalls, recallRequests),
                    percentile(latencies, requests, 0.5), percentile(latencies, requests, 0.95),
                    percentile(cacheLatencies, cacheHits, 0.95), percentile(recallLatencies, recallRequests, 0.95));
        }

        private static Double rate(long numerator, long denominator) {
            return denominator == 0 ? null : (double) numerator / denominator;
        }

        private static Long percentile(Map<Long, Long> counts, long total, double percentile) {
            if (total == 0) {
                return null;
            }
            long target = (long) Math.ceil(total * percentile);
            long running = 0;
            for (var entry : counts.entrySet()) {
                running += entry.getValue();
                if (running >= target) {
                    return entry.getKey();
                }
            }
            throw new IllegalStateException("延迟桶计数与检索量不一致");
        }
    }
}
