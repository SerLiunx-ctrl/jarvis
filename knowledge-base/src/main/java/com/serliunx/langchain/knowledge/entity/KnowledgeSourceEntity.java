package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射可选知识库归属的数据源配置、调度时间和同步状态。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("knowledge_data_source")
public class KnowledgeSourceEntity {
    @TableId(type = IdType.AUTO)
    private UUID id;
    private UUID ownerAccountId;
    private UUID knowledgeBaseId;
    private String name;
    private String sourceType;
    private String location;
    private String connectionName;
    private Integer intervalMinutes;
    private String status;
    private OffsetDateTime nextRunAt;
    private UUID claimId;
    private OffsetDateTime leaseUntil;
    private OffsetDateTime finishedAt;
    private String message;
    private OffsetDateTime createdAt;
}
