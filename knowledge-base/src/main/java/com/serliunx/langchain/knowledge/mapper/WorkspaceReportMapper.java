package com.serliunx.langchain.knowledge.mapper;

import com.serliunx.langchain.knowledge.dto.WorkspaceReport.*;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.*;
import java.util.UUID;
import java.util.List;

/**
 * 按账号汇总全量文档、存储分布、趋势和最近任务，避免逐库轮询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface WorkspaceReportMapper {
    record Totals(long libraries,long files,long bytes,long documents,long published,long active,long failed,long chunks) {}

    /** 统计全部知识库、当前原文件和已发布的索引。 */
    @Select("""
          SELECT (SELECT count(*) FROM knowledge_base WHERE owner_account_id=#{owner}) AS libraries,
                 (SELECT count(*) FROM knowledge_file WHERE owner_account_id=#{owner}) AS files,
                 (SELECT coalesce(sum(size_bytes),0)::bigint FROM knowledge_file WHERE owner_account_id=#{owner}) AS bytes,
                 count(*) AS documents, count(d.indexed_at) AS published,
                 count(*) FILTER (WHERE d.status IN ('PENDING','PROCESSING')) AS active,
                 count(*) FILTER (WHERE d.status='FAILED') AS failed,
                 coalesce(sum(d.chunk_count),0)::bigint AS chunks
          FROM knowledge_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id WHERE k.owner_account_id=#{owner}
          """)
    Totals totals(@Param("owner") UUID owner);

    /** 汇总库内所有文档引用，未授权时不返回记录。 */
    @Select("""
            SELECT count(d.id) AS documents, coalesce(sum(d.size_bytes),0)::bigint AS bytes,
                   coalesce(sum(d.chunk_count),0)::bigint AS chunks,
                   count(d.id) FILTER (WHERE d.status IN ('PENDING','PROCESSING')) AS active
            FROM knowledge_base k LEFT JOIN knowledge_document d ON k.id=d.knowledge_base_id
            WHERE k.id=#{id} AND k.owner_account_id=#{owner} GROUP BY k.id
            """)
    Library library(@Param("owner") UUID owner, @Param("id") UUID id);

    String FIELDS = """
          SELECT d.id, k.id AS knowledge_base_id,k.name AS library,d.file_name,d.format,d.status,d.index_stage AS stage,
                 d.index_processed_chunks AS processed, d.index_total_chunks AS total,d.last_error AS error,d.created_at,
                 coalesce(d.index_progress_at,d.created_at) AS updated_at
          FROM knowledge_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id WHERE k.owner_account_id=#{owner}
          """;

    /** 读取账号最近添加的文档引用。 */
    @Select(FIELDS+" ORDER BY d.created_at DESC,d.id DESC LIMIT 4")
    List<Task> recent(@Param("owner") UUID owner);

    /** 优先展示活动任务，并按状态或库筛选。 */
    @Select(FIELDS+"""
          AND (cast(#{library} as uuid) IS NULL OR k.id=#{library})
          AND (cast(#{status} as text) IS NULL OR d.status=#{status})
          ORDER BY CASE d.status WHEN 'PROCESSING' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END,updated_at DESC,d.id DESC
          """)
    Page<Task> tasks(Page<Task> page,@Param("owner") UUID owner,@Param("library") UUID library,@Param("status") String status);

    /** 按库统计引用原件的总大小。 */
    @Select("""
          SELECT k.name AS label,sum(d.size_bytes)::bigint AS value FROM knowledge_base k
          JOIN knowledge_document d ON d.knowledge_base_id=k.id WHERE k.owner_account_id=#{owner}
          GROUP BY k.id,k.name ORDER BY value DESC,label LIMIT 10
          """)
    List<Measure> storage(@Param("owner") UUID owner);

    /** 读取原文件格式分布。 */
    @Select("SELECT format AS label,count(*) AS value FROM knowledge_file WHERE owner_account_id=#{owner} GROUP BY 1 ORDER BY 2 DESC,1")
    List<Measure> formats(@Param("owner") UUID owner);

    /** 展示当前留存的原文件及切片按创建日期的分布，补齐无数据日。 */
    @Select("""
          WITH days AS (SELECT current_date - i AS day FROM generate_series(0,#{days}-1) i),
          f AS (SELECT created_at::date AS day,count(*) AS n FROM knowledge_file
              WHERE owner_account_id=#{owner} AND created_at>=current_date-#{days}+1 GROUP BY 1),
          c AS (SELECT p.created_at::date AS day,count(*) AS n FROM knowledge_document_chunk p
              JOIN knowledge_document d ON d.id=p.document_id JOIN knowledge_base k ON k.id=d.knowledge_base_id
              WHERE k.owner_account_id=#{owner} AND p.created_at>=current_date-#{days}+1 GROUP BY 1)
          SELECT days.day::text AS day,coalesce(f.n,0) AS files,coalesce(c.n,0) AS chunks
          FROM days LEFT JOIN f USING(day) LEFT JOIN c USING(day) ORDER BY days.day
          """)
    List<Daily> growth(@Param("owner") UUID owner,@Param("days") int days);

    /** 根据检索次数对知识库排序。 */
    @Select("""
          SELECT k.name AS label, sum(a.searches)::bigint AS value FROM knowledge_search_activity a
          JOIN knowledge_base k ON k.id=a.knowledge_base_id AND k.owner_account_id=a.account_id
          WHERE a.account_id=#{owner} AND a.bucket_date>=current_date-#{days}+1
          GROUP BY k.id,k.name ORDER BY value DESC,label LIMIT 10
          """)
    List<Measure> popular(@Param("owner") UUID owner,@Param("days") int days);

    /** 统计应用调用次数。 */
    @Select("""
          SELECT a.name AS label,count(*) AS value FROM knowledge_application_call c
          JOIN knowledge_application a ON a.id=c.application_id AND a.owner_account_id=c.owner_account_id
          WHERE c.owner_account_id=#{owner} AND c.created_at>=current_date-#{days}+1
          GROUP BY a.id,a.name ORDER BY value DESC,label LIMIT 10
          """)
    List<Measure> applications(@Param("owner") UUID owner,@Param("days") int days);

    /** 按库次汇总无命中问题。 */
    @Select("""
          SELECT question AS label,sum(misses)::bigint AS value FROM knowledge_search_activity
          WHERE account_id=#{owner} AND bucket_date>=current_date-#{days}+1 AND misses>0
          GROUP BY question ORDER BY value DESC,label LIMIT 10
          """)
    List<Measure> misses(@Param("owner") UUID owner,@Param("days") int days);

    /** 统计当前失败文档的原因。 */
    @Select("""
          SELECT coalesce(d.last_error,'未记录原因') AS label,count(*) AS value FROM knowledge_document d
          JOIN knowledge_base k ON k.id=d.knowledge_base_id WHERE k.owner_account_id=#{owner} AND d.status='FAILED'
          GROUP BY 1 ORDER BY 2 DESC,1 LIMIT 10
          """)
    List<Measure> errors(@Param("owner") UUID owner);
}
