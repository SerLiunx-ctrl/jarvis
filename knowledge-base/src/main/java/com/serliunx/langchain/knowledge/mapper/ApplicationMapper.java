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
     * @return 知识库可由当前应用访问时返回 {@code true}
     */
    @Select("SELECT EXISTS (SELECT 1 " + ACCESS_SCOPE + " AND kb.id = #{knowledgeBaseId})")
    boolean canAccessKnowledgeBase(@Param("appId") UUID appId, @Param("ownerAccountId") UUID ownerAccountId,
                                   @Param("knowledgeBaseId") UUID knowledgeBaseId);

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
    @Select("SELECT TRUE " + ACCESS_SCOPE + " AND kb.id = #{knowledgeBaseId} FOR UPDATE OF kb")
    Boolean lockKnowledgeBaseForUpdate(@Param("appId") UUID appId, @Param("ownerAccountId") UUID ownerAccountId,
                                       @Param("knowledgeBaseId") UUID knowledgeBaseId);

    /**
     * 复核应用授权并保持知识库开放，供修改库内文档的事务使用。
     *
     * @param appId 已加锁的应用标识
     * @param ownerAccountId 应用所属账号
     * @param knowledgeBaseId 文档所属知识库标识
     * @return 知识库可访问且已锁定时为 {@code true}，否则为 {@code null}
     */
    @Select("SELECT TRUE " + ACCESS_SCOPE + " AND kb.id = #{knowledgeBaseId} FOR NO KEY UPDATE OF kb")
    Boolean lockKnowledgeBaseForDocumentWrite(@Param("appId") UUID appId,
                                              @Param("ownerAccountId") UUID ownerAccountId,
                                              @Param("knowledgeBaseId") UUID knowledgeBaseId);
}
