package com.serliunx.langchain.knowledge.entity;

import com.serliunx.langchain.knowledge.dto.RetrievalTuning.Kind;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 保存单库定向检索规则，同义词用换行分隔。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("knowledge_search_rule")
public class KnowledgeSearchRuleEntity {
    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID knowledgeBaseId;
    private Kind kind;
    private String phrase;
    private String aliases;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private UUID documentId;
    private boolean enabled;
    private OffsetDateTime updatedAt;
}
