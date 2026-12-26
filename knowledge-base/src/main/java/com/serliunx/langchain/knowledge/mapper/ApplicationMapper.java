package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler;
import com.serliunx.langchain.knowledge.dto.PublicKnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.entity.ApplicationEntity;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.type.JdbcType;

import java.util.UUID;

/**
 * 提供应用数据读写，以及同时限定应用、账号和授权关系的外部查询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Mapper
public interface ApplicationMapper extends BaseMapper<ApplicationEntity> {

    String ACCESS_SCOPE = """
            FROM knowledge_application app
            JOIN knowledge_application_grant app_grant ON app_grant.application_id = app.id
            JOIN knowledge_base kb ON kb.id = app_grant.knowledge_base_id
                                  AND kb.owner_account_id = app.owner_account_id
            WHERE app.id = #{appId}
              AND app.owner_account_id = #{ownerAccountId}
              AND app.enabled
              AND (app.key_expires_at IS NULL OR app.key_expires_at > CURRENT_TIMESTAMP)
              AND kb.enabled
            """;

    /**
     * 按应用授权范围分页查询同账号下已启用的知识库。
     *
     * @param page 查询页码和每页数量
     * @param appId 已认证的应用标识
     * @param ownerAccountId 应用所属账号
     * @return 获授权的知识库及分页统计
     */
    @Select("SELECT kb.id, kb.name " + ACCESS_SCOPE + " ORDER BY kb.created_at DESC, kb.id DESC")
    @ConstructorArgs({
            @Arg(column = "id", javaType = UUID.class, jdbcType = JdbcType.OTHER,
                    typeHandler = PostgreSqlUuidTypeHandler.class),
            @Arg(column = "name", javaType = String.class)
    })
    IPage<PublicKnowledgeBaseResponse> selectAccessibleKnowledgeBases(
            IPage<PublicKnowledgeBaseResponse> page, @Param("appId") UUID appId,
            @Param("ownerAccountId") UUID ownerAccountId);

    /**
     * 校验指定知识库存在于启用应用的授权范围内，并可对外访问。
     *
     * @param appId 已认证的应用标识
     * @param ownerAccountId 应用所属账号
     * @param knowledgeBaseId 目标知识库
     * @param permission 所需权限位，0 代表仅验证绑定
     * @return 知识库可由当前应用访问时返回 {@code true}
     */
    @Select("SELECT EXISTS (SELECT 1 " + ACCESS_SCOPE + " AND kb.id = #{knowledgeBaseId}"
            + " AND (app_grant.permissions & #{permission}) = #{permission})")
    boolean canAccessKnowledgeBase(@Param("appId") UUID appId, @Param("ownerAccountId") UUID ownerAccountId,
                                   @Param("knowledgeBaseId") UUID knowledgeBaseId,
                                   @Param("permission") int permission);

    /**
     * 锁定启用的应用，防止事务进行中的授权变更和应用停用。
     *
     * @param appId 已认证的应用标识
     * @param ownerAccountId 应用所属账号
     * @return 锁定成功时为 {@code true}，应用不可用时为 {@code null}
     */
    @Select("""
            SELECT TRUE
              FROM knowledge_application
             WHERE id = #{appId} AND owner_account_id = #{ownerAccountId} AND enabled
               AND (key_expires_at IS NULL OR key_expires_at > CURRENT_TIMESTAMP)
             FOR SHARE
            """)
    Boolean lockEnabledApplication(@Param("appId") UUID appId, @Param("ownerAccountId") UUID ownerAccountId);

    /**
     * 复核应用授权并锁定知识库，供修改或删除该知识库的事务使用。
     *
     * @param appId 已加锁的应用标识
     * @param ownerAccountId 应用所属账号
     * @param knowledgeBaseId 待修改的知识库标识
     * @return 知识库可访问且已锁定时为 {@code true}，否则为 {@code null}
     */
    @Select("SELECT TRUE " + ACCESS_SCOPE + " AND kb.id = #{knowledgeBaseId} AND (app_grant.permissions & 16) = 16 FOR UPDATE OF kb")
    Boolean lockKnowledgeBaseForUpdate(@Param("appId") UUID appId, @Param("ownerAccountId") UUID ownerAccountId,
                                       @Param("knowledgeBaseId") UUID knowledgeBaseId);

    /**
     * 复核应用授权并保持知识库开放，供修改库内文档的事务使用。
     *
     * @param appId 已加锁的应用标识
     * @param ownerAccountId 应用所属账号
     * @param knowledgeBaseId 文档所属知识库标识
     * @param permission 所需的文档写入或管理权限位
     * @return 知识库可访问且已锁定时为 {@code true}，否则为 {@code null}
     */
    @Select("SELECT TRUE " + ACCESS_SCOPE + " AND kb.id = #{knowledgeBaseId} "
            + "AND (app_grant.permissions & #{permission}) = #{permission} FOR NO KEY UPDATE OF kb")
    Boolean lockKnowledgeBaseForDocumentWrite(@Param("appId") UUID appId,
                                              @Param("ownerAccountId") UUID ownerAccountId,
                                              @Param("knowledgeBaseId") UUID knowledgeBaseId,
                                              @Param("permission") int permission);

    /** 读取已锁定应用的建库开关。 */
    @Select("SELECT allow_create FROM knowledge_application WHERE id = #{appId} AND owner_account_id = #{owner}")
    boolean allowsCreate(@Param("appId") UUID appId, @Param("owner") UUID owner);

    /** 通过原子更新同时占用分钟和日额度。冲突时 PostgreSQL 在行锁中复查两个计数器。 */
    @Select(value = """
            INSERT INTO knowledge_application_usage AS u
                (application_id, minute_start, minute_count, day_start, day_count)
            VALUES (#{appId}, date_trunc('minute', CURRENT_TIMESTAMP, 'UTC'), 1,
                    date_trunc('day', CURRENT_TIMESTAMP, 'UTC'), 1)
            ON CONFLICT (application_id) DO UPDATE SET
                minute_start = greatest(u.minute_start, excluded.minute_start),
                minute_count = CASE WHEN u.minute_start < excluded.minute_start THEN 1 ELSE u.minute_count + 1 END,
                day_start = greatest(u.day_start, excluded.day_start),
                day_count = CASE WHEN u.day_start < excluded.day_start THEN 1 ELSE u.day_count + 1 END
            WHERE (#{rpm} = 0 OR u.minute_start < excluded.minute_start OR u.minute_count < #{rpm})
              AND (#{daily} = 0 OR u.day_start < excluded.day_start OR u.day_count < #{daily})
            RETURNING TRUE
            """, affectData = true)
    Boolean takeQuota(@Param("appId") UUID appId, @Param("rpm") int rpm, @Param("daily") int daily);
}
