package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射只读分享链接及经过摘要处理的凭证。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("collaboration_link")
public class CollaborationLinkEntity {
    @TableId(type=IdType.AUTO)
    private UUID id;
    private UUID knowledgeBaseId;
    private String tokenHash;
    private String passwordHash;
    private OffsetDateTime expiresAt;
    private Integer maxViews;
}
