package com.serliunx.langchain.knowledge.index;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 按可领取任务数并行调度文档和整库重建工作，避免排队任务预先持有租约。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix="jarvis.knowledge.index",name="enabled",havingValue="true",matchIfMissing=true)
class IndexDispatcher {
    private final KnowledgeDocumentIndexer documents;
    private final KnowledgeRebuildWorker rebuilds;
    private final JdbcTemplate db;
    private final Semaphore workers;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private boolean preferRebuild;

    IndexDispatcher(KnowledgeDocumentIndexer documents, KnowledgeRebuildWorker rebuilds,
                    JdbcTemplate db, @Value("${jarvis.workload.index-limit}") int limit) {
        this.documents = documents;
        this.rebuilds = rebuilds;
        this.db = db;
        this.workers = new Semaphore(limit);
    }

    @Scheduled(fixedDelayString = "${jarvis.knowledge.index.poll-interval:3s}")
    void dispatch() {
        int free = workers.availablePermits();
        if (free == 0) return;
        var counts = db.queryForObject("""
                SELECT (SELECT count(*) FROM knowledge_document WHERE NOT paused AND ((status='PENDING' AND next_attempt_at<=now())
                            OR (status='PROCESSING' AND lease_until<=now()))),
                       (SELECT count(*) FROM knowledge_rebuild WHERE NOT paused AND (status='PENDING'
                            OR (status='PROCESSING' AND lease_until<now())))
                """, (row,n) -> new long[]{row.getLong(1),row.getLong(2)});
        for (int i = 0; i < free && counts[0]+counts[1]>0 && workers.tryAcquire(); i++) {
            boolean rebuild = counts[0]==0 || (counts[1]>0 && preferRebuild);
            counts[rebuild ? 1 : 0]--;
            preferRebuild = !rebuild;
            executor.execute(() -> {
                try {
                    if (rebuild) rebuilds.poll();
                    else documents.poll();
                } catch (RuntimeException failure) {
                    log.warn("索引调度失败，下一轮将重新领取",failure);
                } finally {
                    workers.release();
                }
            });
        }
    }

    @PreDestroy
    void stop() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(15, TimeUnit.SECONDS)) executor.shutdownNow();
    }
}
