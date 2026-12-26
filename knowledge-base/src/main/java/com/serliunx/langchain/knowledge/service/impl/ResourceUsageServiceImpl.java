package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.quota.PostgresQuotaLedger;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.ResourceQuotaCode;
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 对账号静态资源执行上传预占及周期性对账，对检索、OCR、开放请求按实际发生次数扣减。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class ResourceUsageServiceImpl implements ResourceUsageService {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceUsageServiceImpl.class);
    private static final List<String> COUNTERS = List.of("libraries", "files", "storageBytes", "pendingTasks",
            "chunks", "applications", "sources", "dailySearches", "dailyOcrPages", "openPerMinute",
            "openDaily", "reservedStorageBytes", "reservedFiles");

    private final AccessPolicyService access;
    private final JdbcTemplate db;
    private final PostgresQuotaLedger ledger;
    private final HikariDataSource reservationPool;
    private final JdbcTemplate reservations;
    private final TransactionTemplate independent;

    ResourceUsageServiceImpl(AccessPolicyService access, JdbcTemplate db) throws SQLException {
        this.access = access;
        this.db = db;
        this.ledger = new PostgresQuotaLedger(db);
        // 上传事务已持有主池连接。预占和回滚补偿使用独立小池，避免并发上传时相互等待第二条连接。
        var primary = Objects.requireNonNull(db.getDataSource()).unwrap(HikariDataSource.class);
        reservationPool = new HikariDataSource();
        primary.copyStateTo(reservationPool);
        reservationPool.setPoolName(Objects.toString(primary.getPoolName(), "jarvis") + "-upload-reservation");
        reservationPool.setMinimumIdle(0);
        reservationPool.setMaximumPoolSize(2);
        reservations = new JdbcTemplate(reservationPool);
        independent = new TransactionTemplate(new JdbcTransactionManager(reservationPool));
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @PreDestroy
    void closeReservationPool() {
        reservationPool.close();
    }

    /** 已通过授权的检索按请求计量，查询失败也保留实际消耗。 */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void search(UUID accountId) {
        if (!ledger.tryDay(accountId, "dailySearches")) throw ResourceQuotaCode.SEARCHES.failure();
    }

    /** 逐页校验实时权限，在启动识别前提交一次用量。 */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ocrPage(UUID accountId) {
        access.require(accountId, "document:ocr");
        if (!ledger.tryDay(accountId, "dailyOcrPages")) throw ResourceQuotaCode.OCR.failure();
    }

    /** 同一事务内合并应用自身额度以及所属账号的两个共享额度。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean openCall(UUID accountId) {
        return ledger.tryMinute(accountId, "openPerMinute") && ledger.tryDay(accountId, "openDaily");
    }

    /** 使用独立短事务预占，实际入库时由触发器结算，失败的上传释放预占。 */
    @Override
    public void reserveFile(UUID accountId, UUID objectId, long bytes, boolean newFile) {
        Assert.state(TransactionSynchronizationManager.isActualTransactionActive(), "文件预占必须在上传事务中执行");
        // 在快照隔离事务开始读取后，触发器和提交前回调均看不到独立事务新写入的预占。
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        boolean fixedSnapshot = isolation != null && isolation >= TransactionDefinition.ISOLATION_REPEATABLE_READ;
        independent.executeWithoutResult(status -> reservations.queryForObject(
                "SELECT sys_quota_reserve_file(?, ?, ?, ?)", Object.class, accountId, objectId, bytes, newFile));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 对同内容替换等未新增对象的操作也清理预占。 */
            @Override
            public void beforeCommit(boolean readOnly) {
                if (!fixedSnapshot) release(db);
            }

            /** 快照隔离或业务回滚时独立释放预占，普通成功上传不另开连接。 */
            @Override
            public void afterCompletion(int status) {
                if (fixedSnapshot || status != STATUS_COMMITTED) {
                    try {
                        independent.executeWithoutResult(tx -> release(reservations));
                    } catch (RuntimeException failure) {
                        LOG.warn("文件预占释放失败，将在过期后回收，存储对象 {}", objectId, failure);
                    }
                }
            }

            private void release(JdbcTemplate connection) {
                connection.update("DELETE FROM sys_upload_reservation WHERE object_id = ? AND account_id = ?", objectId, accountId);
            }
        });
    }

    /** 未产生记录的额度补零，窗口切换后立即返回新周期用量。 */
    @Override
    public Map<String, Long> usage(UUID accountId) {
        var usage = ledger.usage(accountId);
        COUNTERS.forEach(key -> usage.putIfAbsent(key, 0L));
        return usage;
    }

    /** 每小时分页按账号对账，跳过繁忙账号，纠偏历史保留 32 天。 */
    @Override
    @Scheduled(cron = "0 17 * * * *", zone = "UTC")
    public void reconcile() {
        db.update("DELETE FROM sys_upload_reservation WHERE expires_at <= CURRENT_TIMESTAMP");
        db.update("DELETE FROM sys_quota_reconciliation WHERE corrected_at < now() - interval '32 days'");
        UUID cursor = null;
        while (true) {
            var ids = db.queryForList("""
                    SELECT id FROM account WHERE (?::uuid IS NULL OR id > ?::uuid) ORDER BY id LIMIT 128
                    """, UUID.class, cursor, cursor);
            if (ids.isEmpty()) break;
            for (UUID id : ids) {
                db.queryForObject("SELECT sys_quota_reconcile(?)", Object.class, id);
            }
            cursor = ids.getLast();
        }
    }
}
