package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMetricsResponse;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;

import java.util.UUID;

/**
 * 提供当前账号工作台的检索指标汇总和趋势。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public interface KnowledgeSearchMetricsService {

    /**
     * 查询本人发起或本人应用发起的检索指标。
     *
     * @param ownerAccountId 当前登录账号
     * @param range 统计时间范围，支持 24h、7d 和 30d
     * @param knowledgeBaseId 可选单库筛选
     * @param multiOnly 是否仅统计多库检索，和单库筛选互斥
     * @param source 可选请求来源
     * @return 仪表盘汇总和有序趋势
     */
    KnowledgeSearchMetricsResponse report(UUID ownerAccountId, String range, UUID knowledgeBaseId,
                                          boolean multiOnly, Source source);
}
