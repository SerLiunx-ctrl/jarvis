package com.serliunx.langchain.knowledge.mapper;

import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

/**
 * 读取已发布切片的原文上下文，保存应用上传请求对应的文档。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface ApplicationContentMapper {

    /** 在指定账号、知识库和文档中查找可用的中心与相邻切片。 */
    @Select("""
            SELECT c.id, c.document_id, c.chunk_index, c.content, c.heading_path, c.created_at,
                   c.page_number, c.sheet_name, c.cell_range
              FROM knowledge_document_chunk anchor
              JOIN knowledge_effective_document d ON d.id = anchor.document_id
              JOIN knowledge_base kb ON kb.id = d.knowledge_base_id
              JOIN knowledge_document_chunk c ON c.document_id = d.id
                AND c.chunk_index BETWEEN anchor.chunk_index - #{radius} AND anchor.chunk_index + #{radius}
             WHERE anchor.id = #{chunkId} AND NOT anchor.disabled AND NOT c.disabled
               AND d.id = #{documentId} AND d.indexed_at IS NOT NULL AND kb.id = #{knowledgeBaseId}
               AND kb.owner_account_id = #{owner}
             ORDER BY c.chunk_index, c.id
            """)
    List<KnowledgeDocumentChunkEntity> context(@Param("owner") UUID owner, @Param("knowledgeBaseId") UUID knowledgeBaseId,
                                              @Param("documentId") UUID documentId, @Param("chunkId") UUID chunkId,
                                              @Param("radius") int radius);

    /** 在知识库写锁内查找同一应用、同一知识库的历史上传。 */
    @Select("""
            SELECT document_id, request_hash FROM knowledge_application_upload
             WHERE application_id = #{appId} AND knowledge_base_id = #{knowledgeBaseId}
               AND idempotency_key = #{key}
            """)
    Upload previous(@Param("appId") UUID appId, @Param("knowledgeBaseId") UUID knowledgeBaseId, @Param("key") String key);

    /** 与上传在同一事务内保留成功的幂等映射，删除文档时级联回收。 */
    @Insert("""
            INSERT INTO knowledge_application_upload(application_id, knowledge_base_id, idempotency_key,
                                                     request_hash, document_id)
            VALUES (#{appId}, #{knowledgeBaseId}, #{key}, #{hash}, #{documentId})
            """)
    void remember(@Param("appId") UUID appId, @Param("knowledgeBaseId") UUID knowledgeBaseId, @Param("key") String key,
                  @Param("hash") byte[] hash, @Param("documentId") UUID documentId);

    record Upload(UUID documentId, byte[] requestHash) {
    }
}
