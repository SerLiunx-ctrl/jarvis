package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 描述工作区任务、消息、文档属性和文本编辑。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class WorkspaceFlow {
    private WorkspaceFlow() {}

    @Schema(description = "任务信息")
    public record Item(
            @Schema(description = "DOCUMENT 或 REBUILD") String kind,
            @Schema(description = "任务标识") UUID id,
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "知识库") String library,
            @Schema(description = "名称") String name,
            @Schema(description = "状态") String state,
            @Schema(description = "阶段") String stage,
            @Schema(description = "已处理数") Integer processed,
            @Schema(description = "总数") Integer total,
            @Schema(description = "说明") String error,
            @Schema(description = "更新时间") OffsetDateTime updatedAt,
            @Schema(description = "任务优先级，-5 至 5，默认 0") int priority) {}

    @Schema(description = "任务动作")
    public record Change(
            @Schema(description = "任务类型") String kind,
            @Schema(description = "任务标识") UUID id,
            @Schema(description = "PAUSE、RESUME、CANCEL 或 RETRY") String action) {}

    @Schema(description = "通知")
    public record Notice(
            @Schema(description = "消息标识") String id,
            @Schema(description = "分类") String category,
            @Schema(description = "内容") String message,
            @Schema(description = "发生时间") OffsetDateTime at,
            @Schema(description = "是否已读") boolean seen) {}

    @Schema(description = "已读请求")
    public record Receipt(
            @Schema(description = "消息标识，留空全部已读") String id) {}

    @Schema(description = "文档属性")
    public record Metadata(
            @Schema(description = "知识库") UUID knowledgeBaseId,
            @Schema(description = "文档") UUID documentId,
            @Schema(description = "读取时版本") UUID revision,
            @Schema(description = "生效时间，含边界") OffsetDateTime validFrom,
            @Schema(description = "失效时间，不含边界") OffsetDateTime validUntil,
            @Schema(description = "自定义属性") Map<String,String> metadata) {}

    @Schema(description = "文本原件")
    public record Text(
            @Schema(description = "原文件标识") UUID fileId,
            @Schema(description = "读取时版本") int version,
            @Schema(description = "UTF-8 原文") String content) {}
}
