package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义文件标签、文件夹及版本历史的接口字段。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "文件历史版本")
public record FileRevision(@Schema(description = "版本号") int version, @Schema(description = "文件名") String fileName,
                           @Schema(description = "字节数") long sizeBytes, @Schema(description = "内容摘要") String sha256,
                           @Schema(description = "归档时间") OffsetDateTime createdAt) {
    @Schema(description = "文件归类")
    public record Organize(@Schema(description = "账号文件标识") UUID fileId,
                           @Schema(description = "文件夹路径，多级用斜杠隔开") String folder,
                           @Schema(description = "文件标签，最多二十个") List<String> tags) {}

    @Schema(description = "回滚文件版本")
    public record Restore(@Schema(description = "账号文件标识") UUID fileId,
                          @Schema(description = "目标历史版本号") int version) {}
}
