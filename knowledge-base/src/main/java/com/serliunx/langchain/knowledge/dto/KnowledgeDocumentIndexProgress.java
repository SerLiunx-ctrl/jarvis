package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.knowledge.index.KnowledgeIndexStage;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 表示文档当前索引任务的阶段、向量化数量和最近更新时间。
 *
 * @param stage 排队、解析、切片、向量化、发布、完成或失败
 * @param processedChunks 当前尝试中已成功向量化的切片数
 * @param totalChunks 当前尝试的切片总数，切片完成前为空
 * @param updatedAt 进度快照更新时间，历史时间未知时为空
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "当前索引任务进度，重建期间与上次成功发布的切片信息独立")
public record KnowledgeDocumentIndexProgress(
        @Schema(description = "阶段，QUEUED 排队，PARSING 解析，CHUNKING 切片，EMBEDDING 向量化，"
                + "PUBLISHING 发布，COMPLETED 完成，FAILED 失败，PAUSED 已暂停，CANCELLED 已取消", example = "EMBEDDING") KnowledgeIndexStage stage,
        @Schema(description = "本次尝试已完成向量化的切片数", minimum = "0", example = "32") int processedChunks,
        @Schema(description = "本次尝试的切片总数，确定总数前为空", minimum = "1", example = "80") Integer totalChunks,
        @Schema(description = "进度快照更新时间，历史时间未知时为空") OffsetDateTime updatedAt) {
}
