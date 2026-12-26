package com.serliunx.langchain.knowledge.mapper;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 按时间桶累加知识库检索指标，并读取当前账号的计数和延迟分布。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Mapper
public interface KnowledgeSearchMetricMapper {

    /**
     * 原子登记批次并累加统计，重复提交同一批次时保留原计数。
     *
     * @param batchId 批次标识，重试时复用
     * @param rows 已按账号、范围、状态和延迟桶聚合的计数
     */
    @Insert("""
            <script>
            WITH accepted AS (
                INSERT INTO knowledge_search_metric_batch (id) VALUES (#{batchId})
                ON CONFLICT (id) DO NOTHING RETURNING id
            ), incoming(owner_account_id, bucket_start, scope_id, channel, cache_use, succeeded, matched, recalled,
                        latency_ceiling_ms, request_count) AS (VALUES
                <foreach collection="rows" item="row" separator=",">
                    (#{row.sample.ownerAccountId}, #{row.sample.bucketStart}, #{row.sample.scope},
                     #{row.sample.channel}, #{row.sample.cacheUse}, #{row.sample.succeeded}, #{row.sample.matched},
                     #{row.sample.recalled}, #{row.sample.latencyCeilingMs}, #{row.count})
                </foreach>
            )
            INSERT INTO knowledge_search_metric (owner_account_id, bucket_start, scope_id, channel, cache_use, succeeded,
                                                 matched, recalled, latency_ceiling_ms, request_count)
            SELECT incoming.* FROM incoming CROSS JOIN accepted WHERE TRUE
            ON CONFLICT (owner_account_id, bucket_start, scope_id, channel, cache_use, succeeded, matched, recalled,
                         latency_ceiling_ms)
            DO UPDATE SET request_count = knowledge_search_metric.request_count + EXCLUDED.request_count
            </script>
            """)
    void accumulate(@Param("batchId") UUID batchId, @Param("rows") List<CountedSample> rows);

    /**
     * 聚合该账号在查询区间和范围内的指标直方图。
     *
     * @param ownerAccountId 当前登录账号
     * @param from 查询区间起点，包含
     * @param to 查询区间终点，不包含
     * @param grain 趋势时间桶粒度，按小时或日
     * @param scope 单库标识或多库标记，省略时汇总全部请求
     * @param channel 请求来源，省略时汇总平台和开放接口
     * @return 分时段的检索计数和延迟分布
     */
    @Select("""
            <script>
            SELECT date_trunc(#{grain}, bucket_start, 'UTC') AS period, cache_use, succeeded, matched, recalled,
                   latency_ceiling_ms, SUM(request_count)::bigint AS request_count
            FROM knowledge_search_metric
            WHERE owner_account_id = #{ownerAccountId} AND bucket_start <![CDATA[>=]]> #{from}
                  AND bucket_start <![CDATA[<]]> #{to}
            <if test="scope != null"> AND scope_id = #{scope} </if>
            <if test="channel != null"> AND channel = #{channel} </if>
            GROUP BY period, cache_use, succeeded, matched, recalled, latency_ceiling_ms
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "period", javaType = OffsetDateTime.class),
            @Arg(column = "cache_use", javaType = String.class),
            @Arg(column = "succeeded", javaType = boolean.class),
            @Arg(column = "matched", javaType = boolean.class),
            @Arg(column = "recalled", javaType = boolean.class),
            @Arg(column = "latency_ceiling_ms", javaType = long.class),
            @Arg(column = "request_count", javaType = long.class)
    })
    List<MetricCount> report(@Param("ownerAccountId") UUID ownerAccountId, @Param("from") OffsetDateTime from,
                             @Param("to") OffsetDateTime to, @Param("grain") String grain,
                             @Param("scope") String scope, @Param("channel") String channel);

    /**
     * 清理超过保留期的检索指标。
     *
     * @param cutoff 清理截止时刻
     */
    @Delete("DELETE FROM knowledge_search_metric WHERE bucket_start < #{cutoff}")
    void pruneMetrics(@Param("cutoff") OffsetDateTime cutoff);

    /**
     * 清理超过保留期的批次登记。
     *
     * @param cutoff 清理截止时刻
     */
    @Delete("DELETE FROM knowledge_search_metric_batch WHERE received_at < #{cutoff}")
    void pruneBatches(@Param("cutoff") OffsetDateTime cutoff);

    record Sample(UUID ownerAccountId, OffsetDateTime bucketStart, String scope, String channel, String cacheUse,
                  boolean succeeded, boolean matched, boolean recalled, long latencyCeilingMs) {
    }

    record CountedSample(Sample sample, long count) {
    }

    record MetricCount(OffsetDateTime period, String cacheUse, boolean succeeded, boolean matched, boolean recalled,
                       long latencyCeilingMs, long requestCount) {
    }
}
