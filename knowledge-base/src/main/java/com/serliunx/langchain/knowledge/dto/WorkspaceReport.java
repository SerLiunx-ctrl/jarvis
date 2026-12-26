package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义账号全量概览、容量分布、检索排名和任务摘要。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description="账号资源和索引状态快照")
public record WorkspaceReport(long libraries, long files, long bytes, long documents, long published, long active,
                              long failed, long chunks, List<Task> recent) {
    @Schema(description="文档索引任务")
    public record Task(UUID id, UUID knowledgeBaseId, String library, String fileName, String format, String status,
                       String stage, int processed, Integer total, String error, OffsetDateTime createdAt,
                       OffsetDateTime updatedAt) {}
    @Schema(description="分类名称与统计值")
    public record Measure(String label,long value) {}
    @Schema(description="单库全部文档引用数、引用总字节数、已发布切片总数及尚在索引的文档数")
    public record Library(long documents, long bytes, long chunks, long active) {}
    @Schema(description="统计日与新增原件、当前留存切片数")
    public record Daily(String day, long files, long chunks) {}
    @Schema(description="账号数据分布，存储按库内引用计算，排名仅显示前十项")
    public record Charts(List<Measure> storage, List<Measure> formats, List<Daily> growth, List<Measure> popular,
                         List<Measure> applications, List<Measure> misses, List<Measure> errors) {}
}
