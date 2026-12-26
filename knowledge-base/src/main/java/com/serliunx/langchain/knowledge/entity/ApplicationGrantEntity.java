package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * 映射应用与获授权知识库之间的关联。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Getter
@Setter
@TableName("knowledge_application_grant")
public class ApplicationGrantEntity {

    @TableId(type = IdType.AUTO)
    private UUID id;

    private UUID applicationId;
    private UUID knowledgeBaseId;
    private int permissions;
}
