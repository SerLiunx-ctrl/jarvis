package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Getter;
import lombok.Setter;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 记录历史文件版本与不可变存储对象间的对应关系。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Getter
@Setter
@TableName("knowledge_file_version")
public class KnowledgeFileVersionEntity {
    @TableId(type = IdType.AUTO)
    private UUID id;
    private UUID fileId;
    private int version;
    private String fileName;
    private long sizeBytes;
    private UUID objectId;
    private String sha256;
    private String storageBucket;
    private UUID legacyKnowledgeBaseId;
    private OffsetDateTime createdAt;
}
