package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 描述知识库术语、定向检索干预和质量监测计划。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class RetrievalTuning {
    private RetrievalTuning() {}

    public enum Kind { SYNONYM, PIN, DEMOTE, HIDE }

    @Schema(name="RetrievalRule",description="检索调优规则，新增不传 id，修改时传完整配置")
    public record Rule(
            @Schema(description="规则标识") UUID id,
            @Schema(description="所属知识库") UUID knowledgeBaseId,
            @Schema(description="同义词、置顶、降权、屏蔽") Kind kind,
            @Schema(description="术语主词或要匹配的完整问题，1 至 120 字符") String phrase,
            @Schema(description="同义词或跨语言别名，1 至 8 个，每项最多 120 字符") List<String> aliases,
            @Schema(description="干预目标文档标识，词典规则留空") UUID documentId,
            @Schema(description="是否启用，默认启用") Boolean enabled,
            @Schema(description="文件名，仅读") String fileName,
            @Schema(description="最后更新时间，仅读") OffsetDateTime updatedAt) {}

    @Schema(name="RetrievalSchedule",description="绑定评测集。启用后以首次成功运行作为基线，后续自动监测变化")
    public record Schedule(
            @Schema(description="知识库标识") UUID knowledgeBaseId,
            @Schema(description="评测集标识") UUID evaluationId,
            @Schema(description="允许相对基线下降的绝对差值，0 至 1，默认 0.05") Double tolerance) {}

    @Schema(name="RetrievalMonitor",description="回归检测状态")
    public record Monitor(
            @Schema(description="关联评测集") UUID evaluationId,
            @Schema(description="评测集名称") String name,
            @Schema(description="允许下降的绝对差值") double tolerance,
            @Schema(description="PENDING 排队、RUNNING 执行中、BASELINE 基线、PASS 通过、REGRESSION 退化、FAILED 失败") String state,
            @Schema(description="最近完成时间") OffsetDateTime checkedAt,
            @Schema(description="状态说明") String message,
            @Schema(description="基线指标") Metrics baseline,
            @Schema(description="最近一次成功评测的指标") Metrics latest) {}

    @Schema(name="RetrievalMetrics",description="评测指标摘要")
    public record Metrics(
            @Schema(description="报告标识") UUID runId,
            @Schema(description="至少命中一个目标的问题占比") double hitAtK,
            @Schema(description="平均召回率") double recallAtK,
            @Schema(description="平均倒数排名") double mrr,
            @Schema(description="P95 延迟，毫秒") long p95Ms) {}
}
