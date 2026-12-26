package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射知识库文档元数据、索引任务的领取状态和文档索引设置快照。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Getter
@Setter
@TableName("knowledge_document")
public class KnowledgeDocumentEntity {

    @TableId(type = IdType.AUTO)
    private UUID id;

    private UUID knowledgeBaseId;
    private UUID fileId;
    private Integer sourceVersion;
    private Integer indexedVersion;
    private String reviewState;
    private String reviewNote;
    private UUID reviewRevision;
    private Integer priority;
    private Boolean curated;
    private UUID searchRevision;
    private String fileName;
    private String format;
    private long sizeBytes;
    private String storageBucket;
    private String status;
    private Boolean paused;
    private OffsetDateTime createdAt;
    private int attemptCount;
    private OffsetDateTime nextAttemptAt;
    private UUID claimId;
    private OffsetDateTime leaseUntil;
    private String lastError;
    private String indexStage;
    private int indexProcessedChunks;
    private Integer indexTotalChunks;
    private OffsetDateTime indexProgressAt;
    private OffsetDateTime indexedAt;
    private Integer chunkCount;
    private String embeddingProvider;
    private String embeddingModel;
    private Integer embeddingDimensions;
    private Integer embeddingInputVersion;
    private Integer chunkSizeCharacters;
    private Integer chunkOverlapCharacters;
}
