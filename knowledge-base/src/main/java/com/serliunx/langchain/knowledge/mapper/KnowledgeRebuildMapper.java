package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeRebuildEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

/**
 * 负责整库重建的快照校验、临时向量及原子发布。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeRebuildMapper extends BaseMapper<KnowledgeRebuildEntity> {

    /** 保存编辑前原文与位置，排除可再生成的向量。 */
    @Insert("""
            INSERT INTO knowledge_chunk_history(document_id, operation, before_state)
            SELECT #{document}, #{operation}, COALESCE(jsonb_agg(to_jsonb(c) - 'embedding' - 'body_search_terms'
                   ORDER BY c.chunk_index), '[]'::jsonb) FROM knowledge_document_chunk c WHERE document_id=#{document}
            """)
    void archive(@Param("document") UUID document, @Param("operation") String operation);

    /** 对整库文档集合及其检索版本取快照。 */
    @Insert("""
            INSERT INTO knowledge_rebuild_item(job_id,document_id,revision)
            SELECT #{id},id,search_revision FROM knowledge_document WHERE knowledge_base_id=#{knowledgeBaseId}
            """)
    int snapshot(KnowledgeRebuildEntity job);

    /** 领取下一个未完成的文档。 */
    @Select("""
            SELECT i.document_id FROM knowledge_rebuild_item i JOIN knowledge_document d ON d.id=i.document_id
            WHERE i.job_id=#{id} AND NOT i.completed AND i.revision=d.search_revision
              AND d.review_state IN ('PUBLISHED','APPROVED') AND d.status IN ('FAILED','READY')
            ORDER BY i.document_id LIMIT 1
            """)
    UUID next(@Param("id") UUID id);

    /** 记录待切换的切片，保留人工维护记录的标识和开关。 */
    @Insert("""
            INSERT INTO knowledge_rebuild_piece(job_id,id,document_id,chunk_index,content,heading_path,
                page_number,sheet_name,cell_range,disabled,embedding)
            VALUES(#{jobId},#{c.id},#{c.documentId},#{c.chunkIndex},#{c.content},#{c.headingPath},
                #{c.pageNumber},#{c.sheetName},#{c.cellRange},#{c.disabled},
                #{c.embedding,jdbcType=OTHER,typeHandler=com.serliunx.langchain.knowledge.index.PgVectorTypeHandler})
            """)
    void stage(@Param("jobId") UUID jobId, @Param("c") KnowledgeDocumentChunkEntity chunk);

    /** 记录本次事务完成的文档。 */
    @Update("UPDATE knowledge_rebuild_item SET completed=true WHERE job_id=#{job} AND document_id=#{doc} AND NOT completed")
    int finishItem(@Param("job") UUID job, @Param("doc") UUID doc);

    /** 确认所有已完成项仍对应最初的文档版本。 */
    @Select("""
            SELECT count(*) FROM knowledge_rebuild_item i JOIN knowledge_document d ON i.document_id=d.id
            WHERE i.job_id=#{id} AND i.completed AND d.knowledge_base_id=#{knowledgeBaseId}
              AND d.search_revision=i.revision AND d.status IN ('FAILED','READY')
              AND d.review_state IN ('PUBLISHED','APPROVED')
            """)
    int verified(KnowledgeRebuildEntity job);

    /** 删除本次原子切换涉及的旧索引。 */
    @Delete("""
            DELETE FROM knowledge_document_chunk c USING knowledge_rebuild_item i
            WHERE i.job_id=#{id} AND c.document_id=i.document_id
            """)
    void removePrevious(@Param("id") UUID id);

    /** 以一条语句发布新索引。 */
    @Insert("""
            INSERT INTO knowledge_document_chunk (id,document_id,chunk_index,content,heading_path,
                page_number,sheet_name,cell_range,disabled,embedding)
            SELECT id,document_id,chunk_index,content,heading_path,page_number,sheet_name,cell_range,disabled,embedding
            FROM knowledge_rebuild_piece WHERE job_id=#{id}
            """)
    void publish(@Param("id") UUID id);

    /** 更新此次发布涉及的模型快照、进度与检索缓存版本。 */
    @Update("""
            UPDATE knowledge_document d SET embedding_model=#{model}, embedding_provider=#{provider},
                embedding_dimensions=#{dimensions}, embedding_input_version=2,
                chunk_size_characters=CASE WHEN #{resetChunking} AND NOT d.curated THEN #{chunkSize}
                    ELSE coalesce(d.chunk_size_characters,#{chunkSize}) END,
                chunk_overlap_characters=CASE WHEN #{resetChunking} AND NOT d.curated THEN #{chunkOverlap}
                    ELSE coalesce(d.chunk_overlap_characters,#{chunkOverlap}) END,
                status='READY', search_revision=gen_random_uuid(), last_error=null, indexed_at=now(),
                index_stage=null,index_progress_at=now(),claim_id=null,lease_until=null,next_attempt_at=null,
                chunk_count=t.n,index_processed_chunks=t.n,index_total_chunks=t.n,attempt_count=1
            FROM (SELECT document_id,count(*)::int AS n FROM knowledge_rebuild_piece
                  WHERE job_id=#{id} GROUP BY document_id) t
            WHERE d.id=t.document_id AND d.knowledge_base_id=#{knowledgeBaseId}
            """)
    int activate(KnowledgeRebuildEntity job);

    /** 级联清理临时向量与文档快照。 */
    @Delete("DELETE FROM knowledge_rebuild_item WHERE job_id=#{id}")
    void clean(@Param("id") UUID id);
}
