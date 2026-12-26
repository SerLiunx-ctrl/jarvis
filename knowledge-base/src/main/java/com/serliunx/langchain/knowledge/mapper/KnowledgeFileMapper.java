package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileEntity;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.type.JdbcType;

import java.util.List;
import java.util.UUID;

/**
 * 提供账号文件、知识库引用和索引原文件定位的数据访问。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Mapper
public interface KnowledgeFileMapper extends BaseMapper<KnowledgeFileEntity> {

    /**
     * 批量查询该账号当前页文件所关联的知识库与文档状态。
     *
     * @param ownerAccountId 当前认证账号
     * @param fileIds 待查询的非空文件标识集合
     * @return 各文件的知识库引用
     */
    @Select("""
            <script>
            SELECT file.id AS file_id, kb.id AS knowledge_base_id, kb.name, document.id AS document_id, document.status
            FROM knowledge_file file
            JOIN knowledge_document document ON document.file_id = file.id
            JOIN knowledge_base kb ON kb.id = document.knowledge_base_id
                                  AND kb.owner_account_id = file.owner_account_id
            WHERE file.owner_account_id = #{ownerAccountId}
              AND file.id IN
              <foreach collection="fileIds" item="fileId" open="(" close=")" separator=",">
                  #{fileId}
              </foreach>
            ORDER BY kb.name, kb.id, document.id
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "file_id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "knowledge_base_id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "name", javaType = String.class),
            @Arg(column = "document_id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "status", javaType = String.class)
    })
    List<ReferenceRow> selectReferences(@Param("ownerAccountId") UUID ownerAccountId,
                                        @Param("fileIds") List<UUID> fileIds);

    /**
     * 按索引任务的文档和知识库定位同账号下的原文件。
     *
     * @param knowledgeBaseId 文档所属知识库
     * @param documentId 文档标识
     * @return 原文件资料，文档已移除时为空
     */
    @Select("""
            SELECT file.*
            FROM knowledge_document document
            JOIN knowledge_base kb ON kb.id = document.knowledge_base_id
            JOIN knowledge_file file ON file.id = document.file_id AND file.owner_account_id = kb.owner_account_id
            WHERE document.knowledge_base_id = #{knowledgeBaseId} AND document.id = #{documentId}
              AND document.review_state IN ('PUBLISHED','APPROVED') AND file.current_version=document.source_version
            """)
    KnowledgeFileEntity selectIndexSource(@Param("knowledgeBaseId") UUID knowledgeBaseId,
                                          @Param("documentId") UUID documentId);

    /**
     * 表示批量查询返回的一条文件引用。
     */
    record ReferenceRow(UUID fileId, UUID knowledgeBaseId, String name, UUID documentId, String status) {
    }
}
