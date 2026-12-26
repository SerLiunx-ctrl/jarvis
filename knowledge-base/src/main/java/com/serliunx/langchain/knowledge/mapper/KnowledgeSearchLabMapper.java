package com.serliunx.langchain.knowledge.mapper;

import com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse.Evidence;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 按账号管理检索评测样本及历史报告，并读取构建共现图谱所需的兼容切片。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeSearchLabMapper {

    /**
     * 新建指定账号的评测集。
     *
     * @param account 账号
     * @param id 评测集
     * @param name 名称
     * @param samples 样本列表
     */
    @Insert("""
            INSERT INTO knowledge_search_evaluation(id,account_id,name,samples)
            VALUES (#{id},#{account},#{name},CAST(#{samples} AS jsonb))
            """)
    void create(@Param("account") UUID account, @Param("id") UUID id,
                @Param("name") String name, @Param("samples") String samples);

    /**
     * 更新评测集并保留历史报告。
     *
     * @param account 账号
     * @param id 评测集
     * @param name 名称
     * @param samples 样本列表
     * @return 更新数量
     */
    @Update("""
            UPDATE knowledge_search_evaluation SET name=#{name},samples=CAST(#{samples} AS jsonb),updated_at=now()
            WHERE account_id=#{account} AND id=#{id}
            """)
    int update(@Param("account") UUID account, @Param("id") UUID id,
               @Param("name") String name, @Param("samples") String samples);

    /**
     * 删除评测集及关联报告。
     *
     * @param account 账号
     * @param id 评测集
     * @return 删除数量
     */
    @Delete("DELETE FROM knowledge_search_evaluation WHERE id=#{id} AND account_id=#{account}")
    int remove(@Param("account") UUID account, @Param("id") UUID id);

    /**
     * 统计账号下的评测集数量。
     *
     * @param account 账号
     * @return 总数
     */
    @Select("SELECT COUNT(*) FROM knowledge_search_evaluation WHERE account_id=#{account}")
    long count(@Param("account") UUID account);

    /**
     * 分页读取评测集，或按标识读取详情。
     *
     * @param account 账号
     * @param id 可选的评测集标识
     * @param limit 每页数量
     * @param offset 第一条记录偏移
     * @return 当前页
     */
    @Select("""
            <script>
            SELECT id,name,samples::text AS samples,updated_at FROM knowledge_search_evaluation
            WHERE account_id=#{account} <if test="id != null"> AND id=#{id} </if>
            ORDER BY updated_at DESC,id LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "name", javaType = String.class),
            @Arg(column = "samples", javaType = String.class),
            @Arg(column = "updated_at", javaType = OffsetDateTime.class)
    })
    List<Dataset> datasets(@Param("account") UUID account, @Param("id") UUID id,
                           @Param("limit") int limit, @Param("offset") long offset);

    record Dataset(UUID id, String name, String samples, OffsetDateTime updatedAt) {
    }

    /**
     * 核对预期目标是否均归属于当前账号。
     *
     * @param account 账号
     * @param ids 文档或切片标识
     * @param chunks 是否查询切片
     * @return 匹配数量
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM knowledge_document d JOIN knowledge_base k ON k.id=d.knowledge_base_id
            <if test="chunks"> JOIN knowledge_document_chunk c ON c.document_id=d.id </if>
            WHERE k.owner_account_id=#{account} AND
            <choose><when test="chunks">c.id</when><otherwise>d.id</otherwise></choose> IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            </script>
            """)
    int countTargets(@Param("account") UUID account, @Param("ids") List<UUID> ids, @Param("chunks") boolean chunks);

    /**
     * 在评测集仍归当前账号时保存一次运行报告。
     *
     * @param account 账号
     * @param id 评测集
     * @param run 运行标识
     * @param report 报告内容
     * @return 保存条数
     */
    @Insert("""
            INSERT INTO knowledge_search_run(id,evaluation_id,report)
            SELECT #{run},id,CAST(#{report} AS jsonb) FROM knowledge_search_evaluation
            WHERE account_id=#{account} AND id=#{id}
            """)
    int saveRun(@Param("account") UUID account, @Param("id") UUID id, @Param("run") UUID run,
                @Param("report") String report);

    /**
     * 统计评测集运行次数。
     *
     * @param account 账号
     * @param id 评测集
     * @return 运行次数
     */
    @Select("""
            SELECT COUNT(*) FROM knowledge_search_run r JOIN knowledge_search_evaluation e ON r.evaluation_id=e.id
            WHERE e.account_id=#{account} AND e.id=#{id}
            """)
    long runCount(@Param("account") UUID account, @Param("id") UUID id);

    /**
     * 分页读取历史运行结果。
     *
     * @param account 账号
     * @param id 评测集
     * @param limit 每页数量
     * @param offset 第一条偏移
     * @return 运行结果
     */
    @Select("""
            SELECT r.report::text FROM knowledge_search_run r JOIN knowledge_search_evaluation e ON r.evaluation_id=e.id
            WHERE e.account_id=#{account} AND e.id=#{id} ORDER BY r.created_at DESC,r.id LIMIT #{limit} OFFSET #{offset}
            """)
    List<String> runs(@Param("account") UUID account, @Param("id") UUID id,
                      @Param("limit") int limit, @Param("offset") long offset);

    /**
     * 按库、模型、可选关键词读取已发布且未禁用的切片作为图谱证据。
     *
     * @param account 账号
     * @param id 知识库
     * @param provider 向量模型提供方
     * @param model 向量模型
     * @param dimensions 维度
     * @param term 可选关键词
     * @param limit 采样上限
     * @return 最近发布的匹配切片
     */
    @Select("""
            <script>
            SELECT d.id AS document_id,d.file_name,c.id,c.chunk_index,c.heading_path,c.content
            FROM knowledge_document_chunk c JOIN knowledge_effective_document d ON d.id=c.document_id
            JOIN knowledge_base k ON d.knowledge_base_id=k.id
            WHERE k.id=#{id} AND k.owner_account_id=#{account} AND NOT c.disabled AND d.indexed_at IS NOT NULL
            AND d.embedding_provider=#{provider} AND d.embedding_model=#{model} AND d.embedding_dimensions=#{dimensions}
            <if test="term != ''">
            AND strpos(lower(normalize(concat_ws(' ',c.heading_path,c.content),NFKC)),lower(normalize(#{term},NFKC))) > 0
            </if>
            ORDER BY d.indexed_at DESC,d.id,c.chunk_index LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "document_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "file_name", javaType = String.class),
            @Arg(column = "id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "chunk_index", javaType = int.class),
            @Arg(column = "heading_path", javaType = String.class),
            @Arg(column = "content", javaType = String.class)
    })
    List<Evidence> graph(@Param("account") UUID account, @Param("id") UUID id, @Param("provider") String provider,
                         @Param("model") String model, @Param("dimensions") int dimensions,
                         @Param("term") String term, @Param("limit") int limit);
}
