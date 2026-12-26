package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射模型目录，凭证列只保存加密信封。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("knowledge_model")
public class KnowledgeModelEntity {
    @TableId(type=IdType.INPUT)
    private UUID id;
    private String kind;
    private String provider;
    private String name;
    private String endpoint;
    private String secret;
    private Integer dimensions;
    private int timeoutSeconds;
    private int concurrency;
    private BigDecimal unitPrice;
    private boolean enabled;
    private OffsetDateTime lastCheck;
    private Boolean healthy;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
