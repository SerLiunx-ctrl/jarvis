package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 返回工作台选定时间范围的检索统计和趋势。
 *
 * @param from 统计开始时间
 * @param to 统计生成时间
 * @param interval 趋势点的时间粒度，按小时或日
 * @param summary 查询范围内的汇总指标
 * @param trend 按时间升序排列的趋势点
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "工作台检索性能")
public record KnowledgeSearchMetricsResponse(
        @Schema(description = "统计起始时间") OffsetDateTime from,
        @Schema(description = "统计截止时间") OffsetDateTime to,
        @Schema(description = "趋势粒度，hour 按小时，day 按日") String interval,
        @Schema(description = "选定区间的汇总指标") Summary summary,
        @Schema(description = "按时间排序的趋势点") List<TrendPoint> trend) {

    /**
     * 包含检索量、结果命中、缓存复用、召回和延迟指标。比率范围为 0 至 1，无样本时为空。
     */
    public record Summary(
            @Schema(description = "通过鉴权及参数校验的检索请求数") long requests,
            @Schema(description = "成功完成的检索请求数，含空结果") long succeeded,
            @Schema(description = "至少返回一个切片的请求数") long matched,
            @Schema(description = "成功请求中返回切片的比例") Double matchRate,
            @Schema(description = "直接从缓存返回的请求数") long cacheHits,
            @Schema(description = "尝试访问检索缓存的请求数") long cacheLookups,
            @Schema(description = "访问检索缓存时发生错误的请求数") long cacheErrors,
            @Schema(description = "尝试访问缓存的请求中直接从缓存返回的比例") Double cacheUseRate,
            @Schema(description = "执行实时召回的请求数") long recallRequests,
            @Schema(description = "执行实时召回并正常完成的请求数") long successfulRecalls,
            @Schema(description = "实时召回请求的执行成功比例") Double recallSuccessRate,
            @Schema(description = "检索耗时 P50，单位为毫秒") Long latencyP50Ms,
            @Schema(description = "检索耗时 P95，单位为毫秒") Long latencyP95Ms,
            @Schema(description = "缓存命中请求的耗时 P95，单位为毫秒") Long cacheLatencyP95Ms,
            @Schema(description = "实时召回请求的耗时 P95，单位为毫秒") Long recallLatencyP95Ms) {
    }

    /**
     * 表示趋势图中一个时段的起点和聚合指标。
     */
    public record TrendPoint(@Schema(description = "时段起点") OffsetDateTime start,
                             @Schema(description = "时段内的指标") Summary metrics) {
    }
}
