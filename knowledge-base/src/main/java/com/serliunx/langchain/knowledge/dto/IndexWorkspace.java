package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.List;
import java.util.UUID;
import java.time.OffsetDateTime;

/**
 * 定义切片维护、批量操作和整库迁移使用的数据结构。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class IndexWorkspace {
    private IndexWorkspace() {}

    @Schema(description = "文档批量操作，单次最多一百项")
    public record Batch(@Schema(description = "知识库标识") UUID knowledgeBaseId,
                        @Schema(description = "引用原件、移除引用、重试失败或重建", allowableValues = {"LINK","UNLINK","RETRY","REINDEX"}) String action,
                        @Schema(description = "引用时提供账号文件标识，其他操作提供文档标识") List<UUID> ids) {}

    @Schema(description = "维护切片，版本不一致时返回冲突")
    public record Edit(@Schema(description = "知识库标识") UUID knowledgeBaseId,
                       @Schema(description = "文档标识") UUID documentId,
                       @Schema(description = "维护页返回的文档版本") UUID revision,
                       @Schema(description = "维护动作", allowableValues = {"ADD","EDIT","MERGE","DELETE","ENABLE","DISABLE","EMBED","RESET"}) String action,
                       @Schema(description = "目标切片标识，新增和恢复自动切分时省略") UUID chunkId,
                       @Schema(description = "新增或修改后的正文") String content,
                       @Schema(description = "标题路径") String headingPath) {}

    @Schema(description = "含已禁用项的切片")
    public record Piece(UUID id, int chunkIndex, String content, String headingPath, Integer pageNumber,
                        String sheetName, String cellRange, boolean disabled) {}

    @Schema(description = "切片管理页")
    public record Editor(UUID revision, boolean curated, PageResult<Piece> chunks) {}

    @Schema(description = "整库重建选项，未指定的模型参数采用知识库当前值")
    public record Migration(@Schema(description = "知识库标识") UUID knowledgeBaseId,
                            @Schema(description = "向量供应商") String embeddingProvider,
                            @Schema(description = "目标模型") String embeddingModel,
                            @Schema(description = "向量维度") Integer embeddingDimensions,
                            @Schema(description = "切片长度上限") Integer chunkSizeCharacters,
                            @Schema(description = "切片重叠长度") Integer chunkOverlapCharacters,
                            @Schema(description = "是否统一已有文档的切片参数，始终保留人工维护内容") Boolean resetChunking) {}

    @Schema(description = "整库重建进度")
    public record Job(@Schema(description = "任务标识") UUID id,
                      @Schema(description = "知识库标识") UUID knowledgeBaseId,
                      @Schema(description = "知识库名称") String knowledgeBaseName,
                      @Schema(description = "任务状态，成功发布后为 READY") String status,
                      @Schema(description = "目标模型") String model,
                      @Schema(description = "目标向量维度") int dimensions,
                      @Schema(description = "已构建文档数") int processed,
                      @Schema(description = "快照中的文档总数") int total,
                      @Schema(description = "失败原因") String error,
                      @Schema(description = "提交时间") OffsetDateTime createdAt,
                      @Schema(description = "最近进度时间") OffsetDateTime updatedAt) {}
}
