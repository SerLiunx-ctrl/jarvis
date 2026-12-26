package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 描述数据源的公开设置和最近一次同步结果，不向客户端返回凭据。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "数据源与同步进度")
public record KnowledgeSource(
        @Schema(description = "数据源标识") UUID id,
        @Schema(description = "目标知识库标识，空值代表仅导入账号文件库") UUID knowledgeBaseId,
        @Schema(description = "数据源名称") String name,
        @Schema(description = "类型，网页、Git 仓库归档、S3 或 WebDAV") Type sourceType,
        @Schema(description = "公开地址，使用服务端别名时为空字符串") String location,
        @Schema(description = "服务端连接别名") String connectionName,
        @Schema(description = "同步间隔，0 代表仅手动") int intervalMinutes,
        @Schema(description = "排队、运行、成功或失败", allowableValues = {"QUEUED", "RUNNING", "SUCCESS", "FAILED"}) String status,
        @Schema(description = "预计下次同步时间") OffsetDateTime nextRunAt,
        @Schema(description = "最近结束时间") OffsetDateTime finishedAt,
        @Schema(description = "最近结果或失败说明") String message) {

    public enum Type { WEB, GIT, S3, WEBDAV }

    @Schema(description = "创建数据源并立即排队")
    public record Create(
            @Schema(description = "目标知识库标识，不填时仅保存至文件库") UUID knowledgeBaseId,
            @Schema(description = "名称，最多 100 字") String name,
            @Schema(description = "数据源类型") Type sourceType,
            @Schema(description = "允许的公开 HTTPS 地址，不允许凭据、查询参数或重定向") String location,
            @Schema(description = "当前账号的服务端连接别名，与公开地址二选一") String connectionName,
            @Schema(description = "同步间隔分钟数，0 表示手动，自动为 5 至 43200") int intervalMinutes) {
    }

    @Schema(description = "调整名称和同步频率")
    public record Update(@Schema(description = "数据源标识") UUID sourceId,
                         @Schema(description = "名称，最多 100 字") String name,
                         @Schema(description = "间隔分钟数，0 或 5 至 43200") int intervalMinutes) {
    }

    @Schema(description = "提交同步任务")
    public record Sync(@Schema(description = "数据源标识") UUID sourceId) {
    }

    @Schema(description = "可用连接")
    public record Connection(@Schema(description = "服务端配置的连接别名") String name,
                             @Schema(description = "连接类型") Type sourceType) {
    }

    @Schema(description = "仅列出本账号可访问的连接")
    public record Options(@Schema(description = "公开地址允许的主机名") List<String> allowedHosts,
                          @Schema(description = "可选连接别名") List<Connection> connections) {
    }
}
