package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.util.UUID;

/**
 * 映射协作组织及创建账号。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("collaboration_team")
public class CollaborationTeamEntity {
    @TableId(type=IdType.AUTO)
    private UUID id;
    private UUID ownerAccountId;
    private String name;
}
