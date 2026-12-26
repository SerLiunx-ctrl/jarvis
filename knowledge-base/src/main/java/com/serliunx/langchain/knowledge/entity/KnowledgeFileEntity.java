package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射账号持有的可复用文件及其原文件存储位置。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Getter
@Setter
@TableName("knowledge_file")
public class KnowledgeFileEntity {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID ownerAccountId;
    private String fileName;
    private String format;
    private long sizeBytes;
    private String storageBucket;
    private UUID legacyKnowledgeBaseId;
    private UUID objectId;
    private Integer currentVersion;
    private String folder;
    private String tagList;
    private String sha256;

    /** 返回对应当前版本的存储对象标识，兼容旧文件。 */
    public UUID storageId() {
        return objectId == null ? id : objectId;
    }

    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
