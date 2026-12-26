package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.util.UUID;

/**
 * 映射组织的部门或用户组。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("collaboration_unit")
public class CollaborationUnitEntity {
    @TableId(type=IdType.AUTO)
    private UUID id;
    private UUID teamId;
    private String kind;
    private String name;
}
