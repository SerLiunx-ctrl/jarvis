package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义知识库运行指标、存储核查和清理操作的返回值。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class KnowledgeOperations {
    private KnowledgeOperations() {}

    @Schema(description="知识库运行状态，管理员可查看聚合数据")
    public record Stats(@Schema(description="近五分钟新生成的索引向量每秒数量，监控不可用为空") Double vectorRate,
            @Schema(description="最近五分钟成功发布的切片数") long published,
            @Schema(description="最近五分钟平均每秒发布片数，包含增量复用") double chunksPerSecond,
            @Schema(description="待处理任务数") long queued,
            @Schema(description="未过期的索引租约数") long running,
            @Schema(description="已超时未重新领取的任务数") long expired,
            @Schema(description="切片表含索引占用字节") long bytes,
            @Schema(description="pgvector 版本") String vectorVersion,
            @Schema(description="向量索引状态") List<VectorIndex> indexes,
            @Schema(description="Redis 检索结果键抽样") Cache cache,
            @Schema(description="近七日检索量最高的库，仅显示标识和次数") List<Hot> popular) {}
    @Schema(description="向量索引观测值")
    public record VectorIndex(@Schema(description="索引名") String name,
            @Schema(description="索引访问方法") String method,
            @Schema(description="统计期内扫描次数") long scans,
            @Schema(description="占用字节数") long bytes,
            @Schema(description="是否有效且可写入") boolean valid) {}
    @Schema(description="Redis 检索缓存抽样")
    public record Cache(@Schema(description="缓存可读") boolean available,
            @Schema(description="采样条目") int keys,
            @Schema(description="样本值总字节，不含键和元数据") long bytes,
            @Schema(description="样本有限") boolean limited) {}
    @Schema(description="热门知识库")
    public record Hot(@Schema(description="库标识") UUID knowledgeBaseId,
            @Schema(description="检索次数") long searches) {}
    @Schema(description="原件与对象存储的差异")
    public record Issue(@Schema(description="检查结果标识") UUID id,
            @Schema(description="原件对象标识") UUID objectId,
            @Schema(description="存储类别") String location,
            @Schema(description="MISSING 缺失、SIZE 长度不符、ORPHAN 无记录") String issue,
            @Schema(description="发现时间") OffsetDateTime checkedAt,
            @Schema(description="文件名，孤立对象为空") String fileName) {}
    @Schema(description="本轮检查统计")
    public record Scan(@Schema(description="核对的登记对象") int checked,
            @Schema(description="核对的本地文件及存储桶对象") int discovered,
            @Schema(description="发现的差异数") int issues,
            @Schema(description="需要分批检查") boolean limited) {}
    @Schema(description="移除已复核的孤立对象")
    public record Clean(@Schema(description="检查结果标识") UUID id,
            @Schema(description="用户确认的对象标识") UUID objectId) {}
}
