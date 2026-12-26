package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.Administration.Monitor;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 控制检索、模型调用和索引任务的并发占用。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface WorkloadService {
    /** 释放任务的自动续租器，不影响已写入的任务状态。 */
    interface Lease extends AutoCloseable {
        /** 停止租约续期。 */
        @Override
        void close();
    }

    /** 长时间解析或排队等待模型时，仅为仍持有领取凭据的任务续租。 */
    Lease heartbeat(UUID taskId, UUID claimId, boolean rebuild);

    /** 缓存命中不占并发，但仍检查账号是否被禁止检索。 */
    void checkCachedSearch(UUID owner);

    /** 仅在需要实际召回时占用检索名额。 */
    <T> T search(UUID owner, Supplier<T> work);

    /** 申请模型并发名额，优先保障交互式检索。 */
    <T> T model(boolean query, Supplier<T> work);

    /** 在当前领取事务内公平选择一个尚有额度的账号的文档或重建任务。 */
    UUID next(boolean rebuild, OffsetDateTime now, int maxAttempts);

    /** 手工切片向量化与后台索引使用同一账号并发限制。 */
    <T> T manual(UUID owner, Supplier<T> work);

    /** 查询指定账号当前占用。 */
    Map<String,Long> usage(UUID accountId);

    /** 汇总跨实例在用名额与任务积压。 */
    Monitor monitor();
}
