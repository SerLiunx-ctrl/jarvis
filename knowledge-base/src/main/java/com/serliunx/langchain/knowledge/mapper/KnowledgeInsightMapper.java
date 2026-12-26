package com.serliunx.langchain.knowledge.mapper;

import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.Counters;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileEntity;
import com.serliunx.langchain.knowledge.dto.TableAnalysis.SheetSource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

/**
 * 在归属及有效索引范围内读取表格原件、图谱证据和健康度指标。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeInsightMapper {
    String COMPATIBLE = """
            d.indexed_at IS NOT NULL AND d.embedding_provider=#{kb.embeddingProvider}
            AND d.embedding_model=#{kb.embeddingModel} AND d.embedding_dimensions=#{kb.embeddingDimensions}
            """;
    String TABLES = """
            FROM knowledge_effective_document d JOIN knowledge_base k ON d.knowledge_base_id=k.id
            JOIN knowledge_file f ON f.id=d.file_id AND f.owner_account_id=k.owner_account_id
            WHERE k.id=#{kb.id} AND k.owner_account_id=#{owner}
              AND d.status='READY' AND d.format IN ('XLS','XLSX') AND f.current_version=d.source_version
              AND d.review_state='PUBLISHED' AND d.indexed_version=d.source_version
              AND NOT EXISTS(SELECT FROM kb_processing p WHERE p.knowledge_base_id=d.knowledge_base_id
                AND (p.sensitive_mode IN ('MASK','BLOCK') OR jsonb_array_length(p.rules->'removePatterns')>0))
              AND NOT EXISTS(SELECT FROM kb_processing_result r WHERE r.document_id=d.id AND r.correction IS NOT NULL)
              AND NOT d.curated AND EXISTS(SELECT FROM knowledge_document_chunk c WHERE c.document_id=d.id)
              AND NOT EXISTS(SELECT FROM knowledge_document_chunk c WHERE c.document_id=d.id AND c.disabled)
              AND
            """ + COMPATIBLE;

    /** 按文档引用、知识库和账号三重校验当前可查询的完整 Excel 数据。 */
    @Select("SELECT f.* " + TABLES + " AND d.id=#{document}")
    KnowledgeFileEntity table(@Param("owner") UUID owner, @Param("kb") KnowledgeBaseResponse kb,
                              @Param("document") UUID document);

    /** 在分页前统计符合名称条件的可用表格。 */
    @Select("SELECT count(*) " + TABLES + " AND strpos(lower(d.file_name),lower(#{name}))>0")
    long countTables(@Param("owner") UUID owner, @Param("kb") KnowledgeBaseResponse kb, @Param("name") String name);

    /** 按上传顺序分页返回可选表格引用。 */
    @Select("SELECT d.id,d.file_name " + TABLES + """
             AND strpos(lower(d.file_name),lower(#{name}))>0 ORDER BY d.created_at DESC,d.id
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<SheetSource> tables(@Param("owner") UUID owner, @Param("kb") KnowledgeBaseResponse kb,
                             @Param("name") String name, @Param("limit") int limit, @Param("offset") long offset);

    record Passage(UUID documentId, String fileName, UUID revision, UUID chunkId, int chunkIndex, Integer pageNumber,
                   String sheetName, String cellRange, String content, boolean shortened, long documentChunks) {}

    /** 读取近期切片，跳过禁用与无效文档。对单篇及整库分别控制取样范围。 */
    @Select("""
            WITH recent AS (
                SELECT d.id,d.file_name,d.indexed_at,d.search_revision
                FROM knowledge_effective_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id
                WHERE k.id=#{kb.id} AND k.owner_account_id=#{owner} AND
            """ + COMPATIBLE + """
                ORDER BY d.indexed_at DESC,d.id LIMIT 501
            )
            SELECT d.id AS document_id,d.file_name,d.search_revision AS revision,c.id AS chunk_id,c.chunk_index,c.page_number,c.sheet_name,
                   c.cell_range,left(c.content,2000) AS content,length(c.content)>2000 AS shortened,c.total
            FROM recent d CROSS JOIN LATERAL (
                SELECT id,chunk_index,page_number,sheet_name,cell_range,content,count(*) OVER () AS total
                FROM knowledge_document_chunk WHERE document_id=d.id AND NOT disabled
                ORDER BY chunk_index LIMIT 128
            ) c ORDER BY d.indexed_at DESC,d.id,c.chunk_index LIMIT 2001
            """)
    List<Passage> passages(@Param("owner") UUID owner, @Param("kb") KnowledgeBaseResponse kb);

    /** 核对两个指定文档完整正文，避免抽样去重误删。 */
    @Select("""
            SELECT d.id AS document_id,d.file_name,d.search_revision AS revision,c.id AS chunk_id,c.chunk_index,c.page_number,c.sheet_name,
                   c.cell_range,left(c.content,2000) AS content,length(c.content)>2000 AS shortened,
                   count(*) OVER(PARTITION BY d.id) AS total
            FROM knowledge_effective_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id
            JOIN knowledge_document_chunk c ON c.document_id=d.id AND NOT c.disabled
            WHERE k.id=#{kb.id} AND k.owner_account_id=#{owner} AND d.id IN (#{left},#{right})
                AND d.status='READY' AND
            """ + COMPATIBLE + " ORDER BY d.id,c.chunk_index LIMIT 257")
    List<Passage> pair(@Param("owner") UUID owner, @Param("kb") KnowledgeBaseResponse kb,
                       @Param("left") UUID left, @Param("right") UUID right);

    /** 一次汇总全库状态、检索覆盖率及启用切片的短文本分布。 */
    @Select("""
            WITH active AS (
                SELECT d.id,count(*) AS chunks,count(*) FILTER(WHERE length(trim(c.content)) < 20) AS short_count
                FROM knowledge_effective_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id
                JOIN knowledge_document_chunk c ON c.document_id=d.id AND NOT c.disabled
                WHERE k.id=#{kb.id} AND k.owner_account_id=#{owner} AND
            """ + COMPATIBLE + """
                GROUP BY d.id
            )
            SELECT count(*) AS documents,count(a.id) AS searchable,
                   count(*) FILTER (WHERE d.valid_until<=now()) AS expired,
                   count(*) FILTER (WHERE d.valid_from>now()) AS future,
                   count(*) FILTER (WHERE d.status='FAILED') AS failed,
                   count(*) FILTER (WHERE d.status IN ('PENDING','PROCESSING')) AS processing,
                   coalesce(sum(a.chunks),0)::bigint AS chunks,coalesce(sum(a.short_count),0)::bigint AS short_chunks
            FROM knowledge_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id
            LEFT JOIN active a ON a.id=d.id WHERE k.id=#{kb.id} AND k.owner_account_id=#{owner}
            """)
    Counters counters(@Param("owner") UUID owner, @Param("kb") KnowledgeBaseResponse kb);
}
