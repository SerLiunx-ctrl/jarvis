package com.serliunx.langchain.knowledge.mapper;

import com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchSettings;
import com.serliunx.langchain.knowledge.index.ExactSearchExpression;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.type.JdbcType;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 查询指定账号的知识库中已发布且与当前向量模型兼容的切片。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Mapper
public interface KnowledgeSearchMapper {

    /**
     * 读取已授权范围中的知识库检索配置。
     *
     * @param owner 账号标识
     * @param ids 目标知识库
     * @return 数据库中显式指定的选项
     */
    @Select("""
            <script>
            SELECT id, search_settings::text FROM knowledge_base WHERE owner_account_id = #{owner} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            ORDER BY id
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "search_settings", javaType = String.class)
    })
    List<Settings> settings(@Param("owner") UUID owner, @Param("ids") List<UUID> ids);

    record Settings(UUID id, String json) {
    }

    /**
     * 按账号保存检索策略，同时刷新检索缓存版本。
     *
     * @param owner 账号标识
     * @param id 知识库标识
     * @param json 检索配置
     * @return 更新记录数
     */
    @Update("""
            UPDATE knowledge_base SET search_settings = CAST(#{json} AS jsonb), search_revision = gen_random_uuid(),
                updated_at = CURRENT_TIMESTAMP WHERE owner_account_id = #{owner} AND id = #{id}
            """)
    int saveSettings(@Param("owner") UUID owner, @Param("id") UUID id, @Param("json") String json);

    /**
     * 聚合各库检索量，使用摘要避免超长问题超出索引项限制。
     *
     * @param owner 账号标识
     * @param ids 已授权知识库
     * @param question 经脱敏的问题摘要，命中时为空字符串
     * @param miss 未命中取一，否则为零
     */
    @Insert("""
            <script>
            INSERT INTO knowledge_search_activity AS a (account_id, knowledge_base_id, question, question_digest, misses)
            SELECT owner_account_id, id, #{question}, sha256(convert_to(#{question}, 'UTF8')), #{miss}
            FROM knowledge_base WHERE owner_account_id = #{owner} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            ORDER BY id
            ON CONFLICT (account_id, bucket_date, knowledge_base_id, question_digest)
            DO UPDATE SET searches = a.searches + 1, misses = a.misses + excluded.misses
            </script>
            """)
    void recordActivity(@Param("owner") UUID owner, @Param("ids") List<UUID> ids,
                        @Param("question") String question, @Param("miss") int miss);

    /**
     * 删除超过指标保留期的问题统计。
     */
    @Delete("DELETE FROM knowledge_search_activity WHERE bucket_date <= CURRENT_DATE - 32")
    void pruneActivity();

    /**
     * 批量读取当前账号检索命中的上下文，排除禁用的切片。
     *
     * @param owner 账号标识
     * @param ids 命中切片
     * @param radius 最大前后切片数
     * @return 按命中标识和原文序号排列的邻近切片
     */
    @Select("""
            <script>
            SELECT hit.id AS hit_id, neighbour.id, neighbour.chunk_index, neighbour.content, neighbour.heading_path
            FROM knowledge_document_chunk hit
            JOIN knowledge_effective_document doc ON doc.id = hit.document_id AND doc.indexed_at IS NOT NULL
            JOIN knowledge_base kb ON kb.id = doc.knowledge_base_id AND kb.owner_account_id = #{owner}
            JOIN knowledge_document_chunk neighbour ON neighbour.document_id = hit.document_id
                AND neighbour.chunk_index BETWEEN hit.chunk_index - #{radius} AND hit.chunk_index + #{radius}
                AND neighbour.id != hit.id AND NOT neighbour.disabled
            WHERE NOT hit.disabled AND hit.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            ORDER BY hit.id, neighbour.chunk_index
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "hit_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "chunk_index", javaType = int.class),
            @Arg(column = "content", javaType = String.class),
            @Arg(column = "heading_path", javaType = String.class)
    })
    List<Neighbour> context(@Param("owner") UUID owner, @Param("ids") List<UUID> ids, @Param("radius") int radius);

    record Neighbour(UUID hitId, UUID id, int index, String content, String heading) {
    }

    /**
     * 读取当前账号所选知识库及其文档的检索缓存版本。
     *
     * @param ownerAccountId 当前认证账号标识
     * @param ids 已校验归属的知识库标识列表
     * @return 按知识库标识排序的数据库提交版本摘要
     */
    @Select("""
            <script>
            SELECT kb.id AS knowledge_base_id, kb.search_revision AS knowledge_base_revision,
                   COALESCE(documents.revision, '') AS document_revision
            FROM knowledge_base kb
            CROSS JOIN LATERAL (
                SELECT encode(sha256(convert_to(string_agg(doc.search_revision::text, ',' ORDER BY doc.id), 'UTF8')), 'hex')
                       AS revision
                FROM knowledge_effective_document doc
                WHERE doc.knowledge_base_id = kb.id
            ) documents
            WHERE kb.owner_account_id = #{ownerAccountId} AND kb.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            ORDER BY kb.id
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "knowledge_base_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "knowledge_base_revision", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "document_revision", javaType = String.class)
    })
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<SearchRevision> findCacheRevisions(@Param("ownerAccountId") UUID ownerAccountId, @Param("ids") List<UUID> ids);

    /**
     * 表示知识库设置及文档在同一数据库快照下的版本。
     */
    record SearchRevision(UUID knowledgeBaseId, UUID knowledgeBaseRevision, String documentRevision) {
    }

    /** 仅为授权范围内、有效且有启用切片的索引选择问题向量模型。 */
    @SelectProvider(type = SearchSql.class, method = "publishedProfiles")
    @ConstructorArgs({
            @Arg(column = "knowledge_base_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "embedding_provider", javaType = String.class),
            @Arg(column = "embedding_model", javaType = String.class),
            @Arg(column = "embedding_dimensions", javaType = Integer.class),
            @Arg(column = "embedding_input_version", javaType = Integer.class)
    })
    List<PublishedProfile> publishedProfiles(@Param("owner") UUID owner,
                                              @Param("settings") List<KnowledgeSearchSettings> settings);

    record PublishedProfile(UUID library, String provider, String model, Integer dimensions, Integer inputVersion) {}

    /**
     * 查找 PostgreSQL 安装 pgvector 扩展时使用的模式，供运算符和类型显式限定。
     *
     * @return 扩展所在的模式名称，扩展未安装时返回 {@code null}
     */
    @Select("""
            SELECT namespace.nspname
            FROM pg_catalog.pg_extension extension
            JOIN pg_catalog.pg_namespace namespace ON namespace.oid = extension.extnamespace
            WHERE extension.extname = 'vector'
            """)
    String findVectorExtensionSchema();

    /**
     * 按指定召回方式查询与账号、知识库和向量模型匹配的切片。
     *
     * @param ownerAccountId 当前认证账号的标识
     * @param knowledgeBaseIds 同一向量模型和输入版本下参与召回的知识库标识
     * @param provider 查询向量的模型提供方
     * @param model 查询向量的模型名称
     * @param dimensions 查询向量的维度
     * @param embeddingInputVersion 与查询向量匹配的文档输入版本
     * @param queryEmbedding 作为检索条件的有效非零向量
     * @param topK 单路召回最多返回的候选数量
     * @param vectorSchema 从系统目录读取的 pgvector 扩展模式
     * @param question 用户输入的原始问题，供标题和正文关键词召回使用
     * @param filters 召回前的文档范围限制
     * @param expression 可选的精确检索表达式
     * @param hidden 按问题屏蔽的文档标识
     * @param approximate 已配置可用的近似向量索引时为真
     * @param recall 召回方式，正文关键词按命中权重排序，标题和向量按余弦距离排序
     * @return 命中的切片、文档来源和实际余弦相似度
     */
    @SelectProvider(type = SearchSql.class, method = "findMatches")
    @ConstructorArgs({
            @Arg(column = "chunk_id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "content", javaType = String.class),
            @Arg(column = "similarity", javaType = double.class),
            @Arg(column = "chunk_index", javaType = int.class),
            @Arg(column = "heading_path", javaType = String.class),
            @Arg(column = "document_id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "file_name", javaType = String.class),
            @Arg(column = "knowledge_base_id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "knowledge_base_name", javaType = String.class),
            @Arg(column = "page_number", javaType = Integer.class),
            @Arg(column = "sheet_name", javaType = String.class),
            @Arg(column = "cell_range", javaType = String.class),
            @Arg(column = "indexed_version", javaType = Integer.class),
            @Arg(column = "source_version", javaType = Integer.class)
    })
    List<KnowledgeSearchMatch> findMatches(@Param("ownerAccountId") UUID ownerAccountId,
                                           @Param("knowledgeBaseIds") List<UUID> knowledgeBaseIds,
                                           @Param("provider") String provider,
                                           @Param("model") String model,
                                           @Param("dimensions") int dimensions,
                                           @Param("embeddingInputVersion") int embeddingInputVersion,
                                           @Param("queryEmbedding") float[] queryEmbedding,
                                           @Param("topK") int topK,
                                           @Param("vectorSchema") String vectorSchema,
                                           @Param("question") String question,
                                           @Param("recall") Recall recall,
                                           @Param("filters") KnowledgeSearchFilters filters,
                                           @Param("expression") ExactSearchExpression expression,
                                           @Param("hidden") List<UUID> hidden,
                                           @Param("approximate") boolean approximate);

    /**
     * 表示标题匹配、全文关键词和向量相似度三路召回。
     */
    enum Recall {
        TITLE, VECTOR, BODY
    }

    /**
     * 为 MyBatis 提供使用显式 pgvector 模式限定的检索语句。
     */
    final class SearchSql {

        private static final String COMPATIBLE_CHUNKS = """
                    FROM knowledge_base knowledge
                    JOIN knowledge_effective_document document ON document.knowledge_base_id = knowledge.id
                    JOIN knowledge_document_chunk chunk ON chunk.document_id = document.id
                    WHERE knowledge.id IN (%2$s)
                      AND knowledge.owner_account_id = #{ownerAccountId,jdbcType=OTHER,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
                      AND document.indexed_at IS NOT NULL AND NOT chunk.disabled
                      AND document.embedding_provider = #{provider}
                      AND document.embedding_model = #{model}
                      AND document.embedding_dimensions = #{dimensions}
                      AND document.embedding_input_version = #{embeddingInputVersion}
                      AND %1$s.vector_dims(chunk.embedding) = #{dimensions}
                      AND %1$s.vector_norm(chunk.embedding) > 0
                """;

        private static final String COSINE_DISTANCE = """
                embedding OPERATOR(%1$s.<=>)
                CAST(#{queryEmbedding,jdbcType=OTHER,typeHandler=com.serliunx.langchain.knowledge.index.PgVectorTypeHandler}
                     AS %1$s.vector)
                """;

        private static final String RESULT_COLUMNS = """
                SELECT nearest.chunk_id, chunk.content, 1.0 - nearest.distance AS similarity,
                       chunk.chunk_index, chunk.heading_path, document.id AS document_id, document.file_name,
                       knowledge.id AS knowledge_base_id, knowledge.name AS knowledge_base_name,
                       chunk.page_number, chunk.sheet_name, chunk.cell_range, document.indexed_version, document.source_version
                FROM nearest
                JOIN knowledge_document_chunk chunk ON chunk.id = nearest.chunk_id
                JOIN knowledge_effective_document document ON document.id = chunk.document_id
                JOIN knowledge_base knowledge ON knowledge.id = document.knowledge_base_id
                """;

        private static final String VECTOR_SQL = """
                WITH candidates AS MATERIALIZED (
                    SELECT chunk.id AS chunk_id, chunk.embedding
                    %1$s
                    %3$s
                ), nearest AS (
                    SELECT chunk_id, %2$s AS distance
                    FROM candidates
                    ORDER BY distance ASC, chunk_id ASC
                    LIMIT #{topK}
                )
                %4$s
                ORDER BY nearest.distance ASC, nearest.chunk_id ASC
                """;

        private static final String HEADING_FILTER = """
                AND strpos(
                    regexp_replace(lower(normalize(chunk.heading_path, NFKC)), '[[:space:][:punct:]、。…“”‘’—·]', '', 'g'),
                    NULLIF(regexp_replace(lower(normalize(CAST(#{question,jdbcType=VARCHAR} AS text), NFKC)),
                        '[[:space:][:punct:]、。…“”‘’—·]', '', 'g'), '')
                ) > 0
                """;

        private static final String BODY_SQL = """
                WITH query_terms AS MATERIALIZED (
                    SELECT knowledge_body_search_terms(CAST(#{question,jdbcType=VARCHAR} AS text), false) AS terms
                ), candidates AS MATERIALIZED (
                    SELECT chunk.id AS chunk_id, chunk.embedding, (
                        SELECT sum(CASE WHEN term COLLATE "C" ~ '[0-9._-]' THEN 3 ELSE 1 END)
                        FROM (
                            SELECT unnest(terms) AS term FROM query_terms
                            INTERSECT
                            SELECT unnest(chunk.body_search_terms)
                        ) AS hits
                    ) AS keyword_score
                    %1$s
                      AND chunk.body_search_terms && (SELECT terms FROM query_terms)
                ), nearest AS (
                    SELECT chunk_id, keyword_score, %2$s AS distance
                    FROM candidates
                    ORDER BY keyword_score DESC, distance ASC, chunk_id ASC
                    LIMIT #{topK}
                )
                %3$s
                ORDER BY nearest.keyword_score DESC, nearest.distance ASC, nearest.chunk_id ASC
                """;

        private static String filters(KnowledgeSearchFilters f) {
            StringBuilder sql = new StringBuilder();
            if (!f.documentIds().isEmpty()) {
                sql.append(" AND document.id IN (").append(placeholders("documentIds", f.documentIds().size(),
                        ",typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler")).append(")");
            }
            if (!f.formats().isEmpty()) {
                sql.append(" AND document.format IN (").append(placeholders("formats", f.formats().size(), "")).append(")");
            }
            if (!f.tags().isEmpty()) {
                sql.append(" AND EXISTS (SELECT 1 FROM knowledge_file f WHERE f.id = document.file_id")
                        .append(" AND f.owner_account_id = knowledge.owner_account_id AND f.tags && ARRAY[")
                        .append(placeholders("tags", f.tags().size(), "")).append("]::text[])");
            }
            if (f.metadata() != null && !f.metadata().isEmpty()) {
                sql.append(" AND document.metadata @> CAST(#{filters.metadataJson} AS jsonb)");
            }
            if (f.from() != null) sql.append(" AND document.created_at >= #{filters.from}");
            if (f.to() != null) sql.append(" AND document.created_at < #{filters.to}");
            return sql.toString();
        }

        private static String placeholders(String field, int size, String handler) {
            return IntStream.range(0, size).mapToObj(i -> "#{filters." + field + "[" + i + "]" + handler + "}")
                    .collect(Collectors.joining(", "));
        }

        /**
         * 各库只能使用与其对应的过滤条件，避免通过模型兼容性提示暴露不可见文档。
         *
         * @param parameters 已合并授权范围的逐库策略
         * @return 参数绑定的可见模型查询语句
         */
        public static String publishedProfiles(Map<String, Object> parameters) {
            if (!(parameters.get("settings") instanceof List<?> settings) || settings.isEmpty()) {
                throw new IllegalArgumentException("缺少检索范围");
            }
            String scope = IntStream.range(0, settings.size()).mapToObj(i -> {
                var setting = (KnowledgeSearchSettings) settings.get(i);
                var prefix = "#{settings[" + i + "].";
                return "(knowledge.id = " + prefix
                        + "knowledgeBaseId,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}"
                        + filters(setting.filters()).replace("#{filters.", prefix + "filters.") + ")";
            }).collect(Collectors.joining(" OR "));
            return """
                    SELECT DISTINCT document.knowledge_base_id, document.embedding_provider, document.embedding_model,
                           document.embedding_dimensions, document.embedding_input_version
                    FROM knowledge_base knowledge
                    JOIN knowledge_effective_document document ON document.knowledge_base_id = knowledge.id
                    WHERE knowledge.owner_account_id = #{owner,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
                      AND document.indexed_at IS NOT NULL
                      AND EXISTS (SELECT 1 FROM knowledge_document_chunk c WHERE c.document_id = document.id AND NOT c.disabled)
                      AND (%s)
                    """.formatted(scope);
        }

        private SearchSql() {
        }

        /**
         * 生成指定召回方式的 SQL，引用系统目录提供的扩展模式，保留其余数据的绑定占位符。
         *
         * @param parameters MyBatis 提供的查询参数映射
         * @return 用于召回切片并计算余弦相似度的 SQL 语句
         * @throws IllegalArgumentException 缺少扩展模式时抛出
         */
        public static String findMatches(Map<String, Object> parameters) {
            if (!(parameters.get("vectorSchema") instanceof String schema) || schema.isEmpty()) {
                throw new IllegalArgumentException("缺少 pgvector 扩展模式");
            }
            if (!(parameters.get("knowledgeBaseIds") instanceof List<?> ids) || ids.isEmpty()) {
                throw new IllegalArgumentException("缺少参与召回的知识库");
            }
            String bindings = IntStream.range(0, ids.size())
                    .mapToObj(index -> "#{knowledgeBaseIds[" + index
                            + "],jdbcType=OTHER,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}")
                    .collect(Collectors.joining(", "));
            String quotedSchema = '"' + schema.replace("\"", "\"\"") + '"';
            String scope = COMPATIBLE_CHUNKS.formatted(quotedSchema, bindings)
                    + filters((KnowledgeSearchFilters) parameters.get("filters"));
            boolean exact=parameters.get("expression") instanceof ExactSearchExpression;
            if (exact) scope += " AND "+((ExactSearchExpression) parameters.get("expression")).predicate();
            if (parameters.get("hidden") instanceof List<?> hidden && !hidden.isEmpty()) {
                scope += " AND document.id NOT IN (" + IntStream.range(0,hidden.size())
                        .mapToObj(i -> "#{hidden["+i+"],typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}")
                        .collect(Collectors.joining(",")) + ")";
            }
            String distance = parameters.get("queryEmbedding") == null
                    ? "1.0::double precision" : COSINE_DISTANCE.formatted(quotedSchema).strip();
            if (parameters.get("recall")==Recall.VECTOR && Boolean.TRUE.equals(parameters.get("approximate"))
                    && parameters.get("dimensions") instanceof Integer dimension && dimension>=1 && dimension<=2000) {
                // 常量维度让查询规划器可以选择只索引指定维度的 HNSW 表达式索引。
                String typed=distance.replaceFirst("^embedding",java.util.regex.Matcher.quoteReplacement(
                        "chunk.embedding::"+quotedSchema+".vector("+dimension+")"));
                return """
                        WITH nearest AS MATERIALIZED (
                            SELECT chunk.id AS chunk_id,%1$s AS distance
                            %2$s AND %3$s.vector_dims(chunk.embedding)=%4$d
                            ORDER BY distance ASC LIMIT #{topK}
                        )
                        %5$s
                        ORDER BY nearest.distance ASC, nearest.chunk_id ASC
                        """.formatted(typed,scope,quotedSchema,dimension,RESULT_COLUMNS);
            }
            return switch ((Recall) parameters.get("recall")) {
                case TITLE -> VECTOR_SQL.formatted(scope, distance, HEADING_FILTER, RESULT_COLUMNS);
                case BODY -> exact ? VECTOR_SQL.formatted(scope,distance,"",RESULT_COLUMNS)
                        : BODY_SQL.formatted(scope, distance, RESULT_COLUMNS);
                case VECTOR -> VECTOR_SQL.formatted(scope, distance, "", RESULT_COLUMNS);
            };
        }
    }
}
