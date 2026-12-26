package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射应用的所属账号、名称、启用状态和密钥摘要。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Getter
@Setter
@TableName("knowledge_application")
public class ApplicationEntity {

    @TableId(type = IdType.AUTO)
    private UUID id;

    private UUID ownerAccountId;
    private String name;
    private boolean enabled;

    @TableField(select = false)
    private byte[] appKeyDigest;

    private OffsetDateTime createdAt;
    private boolean allowCreate;
    private int requestsPerMinute;
    private int dailyQuota;
    private OffsetDateTime keyExpiresAt;
}
