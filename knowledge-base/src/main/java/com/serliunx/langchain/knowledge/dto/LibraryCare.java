package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义资料审核、回收、跨资源查找与工作区偏好。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class LibraryCare {
    private LibraryCare() {}

    @Schema(description="知识库发布设置")
    public record Publication(@Schema(description="知识库标识") UUID knowledgeBaseId,
            @Schema(description="新文档与新版本需提交审核") boolean required,
            @Schema(description="敏感处理策略强制审核") Boolean enforced) {}
    @Schema(description="待审或已发布的文档版本")
    public record Review(@Schema(description="知识库标识") UUID knowledgeBaseId,
            @Schema(description="文档标识") UUID documentId,
            @Schema(description="文件名称") String name,
            @Schema(description="审核状态") String state,
            @Schema(description="原件版本") int latestVersion,
            @Schema(description="发布版本") Integer indexedVersion,
            @Schema(description="审核或归档备注") String note,
            @Schema(description="并发控制标识") UUID revision,
            @Schema(description="索引状态") String status,
            @Schema(description="队列优先级") int priority) {}
    @Schema(description="文档版本审核动作")
    public record Decision(@Schema(description="知识库标识") UUID knowledgeBaseId,
            @Schema(description="文档标识") UUID documentId,
            @Schema(description="列表返回的版本校验标识") UUID revision,
            @Schema(description="SUBMIT 提交、APPROVE 通过、REJECT 驳回、ARCHIVE 归档、REOPEN 重启审核") String action,
            @Schema(description="审核说明，驳回时必填") String note) {}
    @Schema(description="调整当前账号索引队列顺序")
    public record Priority(@Schema(description="DOCUMENT 文档或 REBUILD 整库重建") String kind,
            @Schema(description="任务标识") UUID id,
            @Schema(description="优先级从 -5 到 5，越大越早执行") int priority) {}
    @Schema(description="回收的项目")
    public record BinItem(@Schema(description="回收项标识") UUID id,
            @Schema(description="项目类别") String kind,
            @Schema(description="原始资源标识") UUID targetId,
            @Schema(description="原始名称") String name,
            @Schema(description="保留对象及版本包占用字节数") long bytes,
            @Schema(description="移入时间") OffsetDateTime createdAt,
            @Schema(description="计划清理时间") OffsetDateTime expiresAt) {}
    @Schema(description="同类资源批量回收")
    public record Move(@Schema(description="FILE、DOCUMENT 或 LIBRARY") String kind,
            @Schema(description="移除文档引用时必填") UUID knowledgeBaseId,
            @Schema(description="资源标识，一次最多 100 项") List<UUID> ids) {}
    @Schema(description="批量还原或永久移除")
    public record Resolve(@Schema(description="RESTORE 恢复，PURGE 永久移除") String action,
            @Schema(description="回收项标识，最多 100 项") List<UUID> entryIds) {}
    @Schema(description="个人工作区设置")
    public record Preferences(@Schema(description="新移入项目的保留天数，1 至 365 天") int retentionDays,
            @Schema(description="工作区布局配置，JSON 格式，不含业务数据") String layout) {}
    @Schema(description="工作区搜索结果")
    public record Found(@Schema(description="资源类别") String kind,
            @Schema(description="目标标识") UUID id,
            @Schema(description="知识库标识") UUID library,
            @Schema(description="文档标识") UUID document,
            @Schema(description="名称") String label,
            @Schema(description="匹配的原文片段") String excerpt,
            @Schema(description="切片所属的原件版本") Integer indexedVersion) {}
    public record Original(String name,long size,InputStream content) {}
}
