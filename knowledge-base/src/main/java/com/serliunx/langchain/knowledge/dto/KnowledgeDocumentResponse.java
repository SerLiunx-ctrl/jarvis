package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 表示文档管理和索引提交操作返回的知识库文档信息。
 *
 * @param id 文档标识
 * @param knowledgeBaseId 所属知识库标识
 * @param fileId 引用的账号文件标识
 * @param fileName 文档文件名
 * @param format 文档格式
 * @param sizeBytes 文件大小，单位为字节
 * @param status 最新一轮索引任务的状态
 * @param createdAt 文档创建时间
 * @param indexAttempts 最新一轮任务已领取的索引次数
 * @param chunkCount 最近一次成功发布的切片数量
 * @param indexedAt 最近一次成功发布时间，从未发布时为空
 * @param indexError 最近一次索引失败的公开提示
 * @param indexProgress 当前任务的阶段、切片计数与最近更新时间
 * @param embeddingProvider 该文档的向量模型供应商，历史值未知时为空
 * @param embeddingModel 该文档的向量模型名称，历史值未知时为空
 * @param embeddingDimensions 该文档的向量维度，历史值未知时为空
 * @param chunkSizeCharacters 该文档每个切片的最大字符数，历史值未知时为空
 * @param chunkOverlapCharacters 该文档相邻切片的重叠字符数，历史值未知时为空
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库文档信息")
public record KnowledgeDocumentResponse(
        @Schema(description = "文档标识") UUID id,
        @Schema(description = "所属知识库标识") UUID knowledgeBaseId,
        @Schema(description = "引用的账号文件标识") UUID fileId,
        @Schema(description = "文档文件名") String fileName,
        @Schema(description = "文档格式", allowableValues = {"TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML"}) String format,
        @Schema(description = "文件大小，单位为字节") long sizeBytes,
        @Schema(description = "最新一轮任务状态，PENDING 待索引，PROCESSING 处理中，READY 已完成，FAILED 失败",
                allowableValues = {"PENDING", "PROCESSING", "READY", "FAILED"}, example = "PENDING") String status,
        @Schema(description = "文档创建时间") OffsetDateTime createdAt,
        @Schema(description = "最新一轮任务已领取的索引次数") int indexAttempts,
        @Schema(description = "最近一次成功发布的切片数量，从未发布时为空") Integer chunkCount,
        @Schema(description = "最近一次成功发布时间，从未发布时为空。重建排队、处理中或失败时保留上次发布时间") OffsetDateTime indexedAt,
        @Schema(description = "最近一次索引失败的原因") String indexError,
        @Schema(description = "当前任务的阶段、切片计数与最近更新时间") KnowledgeDocumentIndexProgress indexProgress,
        @Schema(description = "文档索引使用的向量模型供应商，历史值未知时为空") String embeddingProvider,
        @Schema(description = "文档索引使用的向量模型名称，历史值未知时为空") String embeddingModel,
        @Schema(description = "文档索引使用的向量维度，历史值未知时为空") Integer embeddingDimensions,
        @Schema(description = "文档索引每个切片的最大字符数，历史值未知时为空") Integer chunkSizeCharacters,
        @Schema(description = "文档索引相邻切片的重叠字符数，历史值未知时为空") Integer chunkOverlapCharacters,
        @Schema(description = "最近发布的原件版本，未发布时为空") Integer indexedVersion,
        @Schema(description = "最新原件版本") Integer latestVersion,
        @Schema(description = "当前命中的是历史版本") boolean outdated,
        @Schema(description = "审核状态，自动发布的文档为 PUBLISHED") String reviewState,
        @Schema(description = "任务优先级，范围 -5 到 5") Integer priority) {
}
