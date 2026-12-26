package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射知识库数据表，记录知识库的所属账号、名称和索引设置。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Getter
@Setter
@TableName("knowledge_base")
public class KnowledgeBaseEntity {

    @TableId(type = IdType.AUTO)
    private UUID id;

    private UUID ownerAccountId;
    private UUID searchRevision;
    private String name;
    private Boolean enabled;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private String embeddingProvider;
    private String embeddingModel;
    private Integer embeddingDimensions;
    private Integer chunkSizeCharacters;
    private Integer chunkOverlapCharacters;
}
