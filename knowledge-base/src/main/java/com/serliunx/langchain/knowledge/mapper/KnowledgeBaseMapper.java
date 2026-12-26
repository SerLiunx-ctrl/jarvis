package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseSummaryResponse.ApplicationReference;
import com.serliunx.langchain.knowledge.entity.KnowledgeBaseEntity;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

/**
 * 提供知识库表的 MyBatis-Plus 数据访问方法。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Mapper
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBaseEntity> {

    /**
     * 查询当前账号知识库正在使用的模型，历史库的空值按全局默认模型归并。
     *
     * @param ownerAccountId 当前账号标识
     * @param defaultModel 全局默认模型
     * @return 去重并排序后的模型名称
     */
    @Select("""
            SELECT DISTINCT COALESCE(embedding_model, #{defaultModel})
            FROM knowledge_base WHERE owner_account_id = #{ownerAccountId}
            ORDER BY 1
            """)
    List<String> findEmbeddingModels(@Param("ownerAccountId") UUID ownerAccountId, @Param("defaultModel") String defaultModel);

    /**
     * 查询当前账号已绑定知识库的应用，供知识库列表筛选使用。
     *
     * @param ownerAccountId 当前账号标识
     * @return 当前账号的应用标识、名称和启用状态
     */
    @Select("""
            SELECT app.id AS app_id, app.name, app.enabled
            FROM knowledge_application app
            WHERE app.owner_account_id = #{ownerAccountId} AND EXISTS (
                SELECT 1 FROM knowledge_application_grant binding
                JOIN knowledge_base kb ON kb.id = binding.knowledge_base_id
                WHERE binding.application_id = app.id AND kb.owner_account_id = app.owner_account_id
            )
            ORDER BY app.name, app.id
            """)
    @ConstructorArgs({
            @Arg(column = "app_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "name", javaType = String.class),
            @Arg(column = "enabled", javaType = boolean.class)
    })
    List<ApplicationReference> findBoundApplications(@Param("ownerAccountId") UUID ownerAccountId);

    /**
     * 批量统计当前页各知识库的文档引用数量。
     *
     * @param ownerAccountId 当前账号标识
     * @param ids 当前页的知识库标识
     * @return 有文档引用的知识库及数量
     */
    @Select("""
            <script>
            SELECT doc.knowledge_base_id, count(*) AS document_count
            FROM knowledge_document doc JOIN knowledge_base kb ON kb.id = doc.knowledge_base_id
            WHERE kb.owner_account_id = #{ownerAccountId} AND kb.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            GROUP BY doc.knowledge_base_id
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "knowledge_base_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "document_count", javaType = long.class)
    })
    List<DocumentCount> findDocumentCounts(@Param("ownerAccountId") UUID ownerAccountId, @Param("ids") List<UUID> ids);

    /**
     * 批量读取当前页各知识库绑定的应用信息。
     *
     * @param ownerAccountId 当前账号标识
     * @param ids 当前页的知识库标识
     * @return 当前账号的应用绑定关系
     */
    @Select("""
            <script>
            SELECT binding.knowledge_base_id, app.id AS app_id, app.name, app.enabled
            FROM knowledge_application_grant binding
            JOIN knowledge_application app ON app.id = binding.application_id
            JOIN knowledge_base kb ON kb.id = binding.knowledge_base_id AND kb.owner_account_id = app.owner_account_id
            WHERE kb.owner_account_id = #{ownerAccountId} AND kb.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            ORDER BY app.name, app.id
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "knowledge_base_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "app_id", javaType = UUID.class, typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "name", javaType = String.class),
            @Arg(column = "enabled", javaType = boolean.class)
    })
    List<ApplicationBinding> findApplicationBindings(@Param("ownerAccountId") UUID ownerAccountId, @Param("ids") List<UUID> ids);

    record DocumentCount(UUID knowledgeBaseId, long count) {
    }

    record ApplicationBinding(UUID knowledgeBaseId, UUID appId, String name, boolean enabled) {
    }
}
