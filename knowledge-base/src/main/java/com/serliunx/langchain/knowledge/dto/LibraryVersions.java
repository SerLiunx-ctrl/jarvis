package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import java.time.OffsetDateTime;

/**
 * 定义知识库版本列表、差异与迁移结果。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class LibraryVersions {
    private LibraryVersions() {}

    @Schema(description = "知识库版本")
    public record Snapshot(
            @Schema(description = "版本标识") UUID id,
            @Schema(description = "说明") String label,
            @Schema(description = "上次发布版本") boolean published,
            @Schema(description = "压缩后大小") long sizeBytes,
            @Schema(description = "文档数") int documents,
            @Schema(description = "保存时间") OffsetDateTime createdAt) {}

    @Schema(description = "创建版本")
    public record Create(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "版本说明，最多 100 字") String label) {}

    @Schema(description = "应用版本")
    public record Apply(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "版本标识") UUID versionId,
            @Schema(description = "同时标为已发布") boolean publish,
            @Schema(description = "读取差异时的当前库版本") UUID revision) {}

    @Schema(description = "版本差异")
    public record Diff(
            @Schema(description = "当前库修订标识") UUID revision,
            @Schema(description = "模型或配置是否变化") boolean settingsChanged,
            @Schema(description = "将新增的文档") List<String> added,
            @Schema(description = "将移除的文档") List<String> removed,
            @Schema(description = "将恢复内容或属性的文档") List<String> changed) {}

    @Schema(description = "恢复结果")
    public record Restored(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "文档数") int documents,
            @Schema(description = "已迁移切片数") int chunks,
            @Schema(description = "提醒") List<String> warnings) {}
}
