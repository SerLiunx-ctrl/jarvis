package com.serliunx.langchain.knowledge.metrics;

import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMetricMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMetricMapper.CountedSample;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMetricMapper.Sample;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 在内存中累加检索统计，并由后台按分钟桶批量持久化。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Slf4j
@Component
public class KnowledgeSearchMetricsRecorder {

    public static final String MULTI_SCOPE = "MULTI";
    private static final int MAX_BUFFERED_BUCKETS = 32_000;
    private static final int BATCH_SIZE = 250;
    private static final int MAX_BATCHES_PER_FLUSH = 8;
    private static final int RETENTION_DAYS = 32;

    private final KnowledgeSearchMetricMapper mapper;
    private final Map<Sample, Long> pending = new LinkedHashMap<>();
    private Batch retry;
    private long discarded;

    KnowledgeSearchMetricsRecorder(KnowledgeSearchMetricMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 记录一次已校验请求的检索结果和耗时。
     *
     * @param ownerAccountId 所属账号
     * @param libraryId 单库检索的知识库标识，多库检索传空值
     * @param source 平台或开放接口
     * @param cacheUse 本次请求的缓存访问结果
     * @param succeeded 检索成功返回时为真
     * @param matched 检索返回至少一个切片时为真
     * @param recalled 本次请求实际执行检索时为真
     * @param startedNanos 请求检索开始时的单调时钟读数
     */
    public void record(UUID ownerAccountId, UUID libraryId, Source source, CacheUse cacheUse, boolean succeeded,
                       boolean matched, boolean recalled, long startedNanos) {
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        var sample = new Sample(ownerAccountId, OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES),
                libraryId == null ? MULTI_SCOPE : libraryId.toString(), source.name(), cacheUse.name(), succeeded,
                matched, recalled, latencyCeiling(elapsed));
        synchronized (pending) {
            if (pending.size() >= MAX_BUFFERED_BUCKETS && !pending.containsKey(sample)) {
                discarded++;
                return;
            }
            pending.merge(sample, 1L, Long::sum);
        }
    }

    /**
     * 将内存中的计数写入 PostgreSQL，失败的批次保留标识以便安全重试。
     */
    @Scheduled(fixedDelayString = "${jarvis.knowledge.search-metrics.flush-interval:5s}")
    public synchronized void flush() {
        for (int index = 0; index < MAX_BATCHES_PER_FLUSH; index++) {
            if (retry == null) {
                retry = drain();
            }
            if (retry == null) {
                return;
            }
            try {
                mapper.accumulate(retry.id(), retry.rows());
                retry = null;
            } catch (DataAccessException exception) {
                log.warn("检索指标批次写入失败，异常类型为 {}", exception.getClass().getSimpleName());
                return;
            }
        }
    }

    /**
     * 按保留期清理历史指标和批次登记。
     */
    @Scheduled(cron = "0 20 3 * * *", zone = "UTC")
    public void prune() {
        var cutoff = OffsetDateTime.now(ZoneOffset.UTC).minusDays(RETENTION_DAYS);
        mapper.pruneMetrics(cutoff);
        mapper.pruneBatches(cutoff);
    }

    private Batch drain() {
        synchronized (pending) {
            if (discarded > 0) {
                log.warn("检索指标缓冲区已满，丢弃 {} 条统计样本", discarded);
                discarded = 0;
            }
            if (pending.isEmpty()) {
                return null;
            }
            var rows = new ArrayList<CountedSample>(Math.min(BATCH_SIZE, pending.size()));
            var iterator = pending.entrySet().iterator();
            while (iterator.hasNext() && rows.size() < BATCH_SIZE) {
                var entry = iterator.next();
                rows.add(new CountedSample(entry.getKey(), entry.getValue()));
                iterator.remove();
            }
            return new Batch(UUID.randomUUID(), rows);
        }
    }

    private static long latencyCeiling(long elapsed) {
        long step = elapsed <= 500 ? 10 : elapsed <= 5_000 ? 100 : 1_000;
        return Math.ceilDiv(elapsed, step) * step;
    }

    /**
     * 标记请求来自平台工作区还是应用开放接口。
     */
    public enum Source { PLATFORM, OPEN_API }

    /**
     * 标记缓存命中、未命中、跳过或访问失败。
     */
    public enum CacheUse { HIT, MISS, SKIPPED, ERROR }

    private record Batch(UUID id, List<CountedSample> rows) {
    }
}
