package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 返回账号文件的基础资料及各知识库的引用。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "账号文件")
public record KnowledgeFileResponse(
        @Schema(description = "文件标识") UUID id,
        @Schema(description = "文件名") String fileName,
        @Schema(description = "原文件格式", allowableValues = {"TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML"}) String format,
        @Schema(description = "文件大小，单位为字节") long sizeBytes,
        @Schema(description = "文件上传时间") OffsetDateTime createdAt,
        @Schema(description = "文件资料最近修改时间") OffsetDateTime updatedAt,
        @Schema(description = "引用该文件的知识库数量") int referenceCount,
        @Schema(description = "引用该文件的知识库及索引状态") List<KnowledgeFileReference> references,
        @Schema(description = "逻辑文件夹路径，为空表示根目录") String folder,
        @Schema(description = "文件标签") List<String> tags,
        @Schema(description = "当前文件版本") int currentVersion,
        @Schema(description = "文件内容摘要，历史文件可为空") String sha256) {
}
