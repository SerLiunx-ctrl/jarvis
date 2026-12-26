package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.quota.concurrent.RedisPermitPool;
import com.serliunx.langchain.knowledge.dto.Administration.Monitor;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 通过 Redis 控制在线请求并发，在 PostgreSQL 领取事务内公平分配索引任务。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@Slf4j
class WorkloadServiceImpl implements WorkloadService {
    private final ScheduledThreadPoolExecutor renewal = new ScheduledThreadPoolExecutor(2,
            Thread.ofPlatform().daemon().name("index-renew-",0).factory());
    private final AccessPolicyService policy;
    private final RedisPermitPool pool;
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;
    private final int searchLimit;
    private final int indexLimit;
    private final int modelLimit;
    private final String searches;
    private final String models;
    private final Duration claimLease;

    WorkloadServiceImpl(AccessPolicyService policy, StringRedisTemplate redis, JdbcTemplate db,
                        TransactionTemplate transaction, @Value("${jarvis.workload.search-limit}") int searchLimit,
                        @Value("${jarvis.workload.index-limit}") int indexLimit,
                        @Value("${jarvis.workload.model-limit}") int modelLimit,
                        @Value("${jarvis.workload.key-prefix}") String prefix,
                        @Value("${jarvis.knowledge.index.claim-lease:10m}") Duration claimLease) {
        Assert.isTrue(searchLimit>0 && indexLimit>0 && modelLimit>0, "集群并发上限必须为正整数");
        this.policy = policy;
        this.pool = new RedisPermitPool(redis);
        this.db = db;
        this.transaction = transaction;
        this.searchLimit = searchLimit;
        this.indexLimit = indexLimit;
        this.modelLimit = modelLimit;
        this.searches = prefix + "{search}";
        this.models = prefix + "{embedding}";
        this.claimLease = claimLease;
        renewal.setRemoveOnCancelPolicy(true);
    }

    @PreDestroy
    void shutdown() {
        renewal.shutdownNow();
        pool.close();
    }

    /** 防止旧任务在租约失效、被接管或已发布后延长自己的占用。 */
    @Override
    public Lease heartbeat(UUID taskId, UUID claimId, boolean rebuild) {
        String table = rebuild ? "knowledge_rebuild" : "knowledge_document";
        return renew("UPDATE " + table + " SET lease_until=? WHERE id=? AND claim_id=? "
                        + "AND status='PROCESSING' AND lease_until>now()", taskId, claimId);
    }

    private Lease renew(String sql, UUID taskId, UUID token) {
        long delay = Math.max(100, claimLease.toMillis()/3);
        var future = renewal.scheduleWithFixedDelay(() -> {
            try {
                db.update(sql, OffsetDateTime.now().plus(claimLease), taskId, token);
            } catch (DataAccessException failure) {
                log.warn("索引任务 {} 暂时无法续租，写回时将重新检查租约", taskId);
            }
        }, delay, delay, TimeUnit.MILLISECONDS);
        return () -> future.cancel(false);
    }

    /** 零并发配置关闭检索，包括已有的缓存。 */
    @Override
    public void checkCachedSearch(UUID owner) {
        if (policy.limit(owner,"searchConcurrency")==0) throw BUSY.error("当前账号没有检索并发名额");
    }

    /** 超出当前账号或集群的检索并发时快速拒绝。 */
    @Override
    public <T> T search(UUID owner, Supplier<T> work) {
        try (var permit = acquire(searches, searchLimit, searches + ":" + owner, policy.limit(owner, "searchConcurrency"))) {
            if (permit == null) throw BUSY.error("检索并发已达上限，请稍后重试");
            return work.get();
        }
    }

    private RedisPermitPool.Permit acquire(String global, int total, String key, long max) {
        try {
            return pool.acquire(global, total, key, max);
        } catch (DataAccessException failure) {
            throw UNAVAILABLE.error("并发控制服务暂不可用");
        }
    }

    /** 为实时问题预留一个模型名额，后台批次按可用容量等待。 */
    @Override
    public <T> T model(boolean query, Supplier<T> work) {
        String key = models + (query ? ":queries" : ":jobs");
        long deadline = System.nanoTime() + (query ? Duration.ofSeconds(2) : claimLease.dividedBy(2)).toNanos();
        do {
            try (var permit = acquire(models, modelLimit, key, query ? modelLimit : Math.max(1,modelLimit-1))) {
                if (permit != null) return work.get();
            }
            try {
                Thread.sleep(query ? 40 : 200);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw UNAVAILABLE.error("模型调用等待已中断");
            }
        } while (System.nanoTime() < deadline);
        throw BUSY.error("模型服务繁忙，请稍后重试");
    }

    private boolean available(OffsetDateTime now) {
        db.queryForObject("SELECT singleton FROM sys_index_lock FOR UPDATE", Boolean.class);
        return db.queryForObject("SELECT count(*) FROM sys_index_occupancy WHERE lease_until>?", Long.class, now)<indexLimit;
    }

    /** 领取锁只覆盖名额检查及写入，不跨越解析、下载和外部模型调用。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID next(boolean rebuild, OffsetDateTime now, int maxAttempts) {
        if (!available(now)) return null;
        String candidates = rebuild
                ? "SELECT id,knowledge_base_id,priority,updated_at AS since FROM knowledge_rebuild WHERE NOT paused AND (status='PENDING' OR (status='PROCESSING' AND lease_until<?))"
                : "SELECT id,knowledge_base_id,priority,created_at AS since FROM knowledge_document WHERE NOT paused AND review_state IN ('APPROVED','PUBLISHED') AND attempt_count<? AND "
                    + "((status='PENDING' AND next_attempt_at<=?) OR (status='PROCESSING' AND lease_until<=?))";
        Object[] args = rebuild ? new Object[]{now, now} : new Object[]{maxAttempts,now,now,now};
        return db.query("""
                WITH candidates AS (%s), busy AS (
                    SELECT account_id,count(*) AS n FROM sys_index_occupancy WHERE lease_until>? GROUP BY account_id
                )
                SELECT c.id,b.owner_account_id FROM candidates c
                JOIN knowledge_base b ON b.id=c.knowledge_base_id
                LEFT JOIN busy u ON u.account_id=b.owner_account_id
                LEFT JOIN sys_index_dispatch f ON f.account_id=b.owner_account_id
                WHERE sys_quota_limit(b.owner_account_id,'indexConcurrency') NOT BETWEEN 0 AND coalesce(u.n,0)
                ORDER BY f.dispatched_at NULLS FIRST,
                         c.since - c.priority * interval '5 minutes', c.id LIMIT 1
                """.formatted(candidates), (rs, n) -> new UUID[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)},args)
                .stream().findFirst().map(ids -> {
                    db.update("""
                            INSERT INTO sys_index_dispatch(account_id) VALUES (?)
                            ON CONFLICT(account_id) DO UPDATE SET dispatched_at=clock_timestamp()
                            """,ids[1]);
                    return ids[0];
                }).orElse(null);
    }

    /** 使用短事务为手工编辑占位，异常退出由租约回收。 */
    @Override
    public <T> T manual(UUID owner, Supplier<T> work) {
        UUID token = UUID.randomUUID();
        transaction.executeWithoutResult(status -> {
            var now = OffsetDateTime.now();
            long limit = policy.limit(owner,"indexConcurrency");
            if (!available(now) || (limit>=0 && occupancy(owner)>=limit)) throw BUSY.error("向量化并发已达上限");
            db.update("DELETE FROM sys_manual_embedding WHERE lease_until<=now()");
            db.update("INSERT INTO sys_manual_embedding VALUES (?,?,?)", token, owner, now.plus(claimLease));
        });
        try (var lease = renew("UPDATE sys_manual_embedding SET lease_until=? WHERE id=? AND account_id=? "
                + "AND lease_until>now()", token, owner)) {
            return work.get();
        } finally {
            db.update("DELETE FROM sys_manual_embedding WHERE id=?", token);
        }
    }

    private long occupancy(UUID owner) {
        return db.queryForObject("SELECT count(*) FROM sys_index_occupancy WHERE account_id=? AND lease_until>now()",
                Long.class,owner);
    }

    /** 当前账号的检索与索引占用。 */
    @Override
    public Map<String, Long> usage(UUID accountId) {
        return Map.of("searchConcurrency", pool.count(searches + ":" + accountId), "indexConcurrency", occupancy(accountId));
    }

    /** 展示真实集群占用，包含等待重新领取的超时任务。 */
    @Override
    public Monitor monitor() {
        return db.queryForObject("""
                SELECT count(*), count(*) FILTER (WHERE enabled),
                  (SELECT coalesce(sum(used),0) FROM sys_quota_usage WHERE quota_key='storageBytes'),
                  (SELECT count(*) FROM sys_index_occupancy WHERE lease_until>now()),
                  (SELECT count(*) FROM knowledge_document WHERE status='PENDING' OR (status='PROCESSING' AND lease_until<=now()))
                  + (SELECT count(*) FROM knowledge_rebuild WHERE status='PENDING' OR (status='PROCESSING' AND lease_until<=now()))
                FROM account
                """, (rs,n) -> new Monitor(rs.getLong(1),rs.getLong(2),rs.getLong(3),pool.count(searches),
                rs.getLong(4),rs.getLong(5),searchLimit,indexLimit,modelLimit,pool.count(models)));
    }
}
