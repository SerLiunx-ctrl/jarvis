package com.serliunx.langchain.framework.quota;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 读取账号配额台账，并在调用方事务中按 UTC 固定窗口原子扣减次数。
 * 各业务模块提供 sys_quota_limit 函数和统一用量表、视图。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class PostgresQuotaLedger {

    private final JdbcTemplate db;

    /** 使用业务数据源，确保同一请求的多个窗口能够一并提交或回滚。 */
    public PostgresQuotaLedger(JdbcTemplate db) {
        this.db = db;
    }

    /** 同时读取静态资源、当前分钟和当前日的已用量。 */
    public Map<String, Long> usage(UUID accountId) {
        var result = new LinkedHashMap<String, Long>();
        db.query("SELECT quota_key, used FROM sys_quota_usage WHERE account_id = ?",
                row -> { result.put(row.getString(1), row.getLong(2)); }, accountId);
        return result;
    }

    /** 尝试消耗当前 UTC 日的一次配额，为零时拒绝，不限额时仍计量。 */
    public boolean tryDay(UUID accountId, String key) {
        return consume(accountId, key, "day");
    }

    /** 尝试消耗当前 UTC 分钟的一次配额，多实例争用时在行锁中复核上限。 */
    public boolean tryMinute(UUID accountId, String key) {
        return consume(accountId, key, "minute");
    }

    private boolean consume(UUID accountId, String key, String unit) {
        return Boolean.TRUE.equals(db.queryForObject("""
                WITH policy AS MATERIALIZED (
                    SELECT sys_quota_limit(?, ?) AS cap
                ), taken AS (
                    INSERT INTO sys_quota_window AS w (account_id, quota_key, window_unit, window_start, used)
                    SELECT ?, ?, ?, date_trunc(?, CURRENT_TIMESTAMP, 'UTC'), 1
                    FROM policy WHERE cap <> 0
                    ON CONFLICT (account_id, quota_key) DO UPDATE SET
                        window_start = greatest(w.window_start, excluded.window_start),
                        used = CASE WHEN w.window_start < excluded.window_start THEN 1 ELSE w.used + 1 END
                    WHERE (SELECT cap FROM policy) < 0 OR w.window_start < excluded.window_start
                        OR w.used < (SELECT cap FROM policy)
                    RETURNING 1
                ) SELECT EXISTS (SELECT 1 FROM taken)
                """, Boolean.class, accountId, key, accountId, key, unit, unit));
    }
}
