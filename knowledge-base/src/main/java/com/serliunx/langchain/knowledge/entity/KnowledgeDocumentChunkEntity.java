package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.serliunx.langchain.knowledge.index.PgVectorTypeHandler;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.type.JdbcType;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射知识库文档切片的正文、位置、标题路径和检索向量。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Getter
@Setter
@TableName(value = "knowledge_document_chunk", autoResultMap = true)
public class KnowledgeDocumentChunkEntity {

    @TableId(type = IdType.AUTO)
    private UUID id;

    private UUID documentId;
    private int chunkIndex;
    private String content;
    private String headingPath;
    private Integer pageNumber;
    private String sheetName;
    private String cellRange;
    private Boolean disabled;

    @TableField(jdbcType = JdbcType.OTHER, typeHandler = PgVectorTypeHandler.class)
    private float[] embedding;

    private OffsetDateTime createdAt;
}
