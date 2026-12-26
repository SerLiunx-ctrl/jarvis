package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Getter;
import lombok.Setter;
import java.util.UUID;
import java.time.OffsetDateTime;

/**
 * 映射整库重建任务及其目标配置、租约和进度。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("knowledge_rebuild")
public class KnowledgeRebuildEntity {
    @TableId(type = IdType.AUTO)
    private UUID id;
    private UUID knowledgeBaseId;
    private UUID revision;
    private String provider;
    private String model;
    private int dimensions;
    private int chunkSize;
    private int chunkOverlap;
    private boolean resetChunking;
    private int total;
    private int processed;
    private int itemAttempts;
    private String status;
    private String error;
    private UUID claimId;
    private OffsetDateTime leaseUntil;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
