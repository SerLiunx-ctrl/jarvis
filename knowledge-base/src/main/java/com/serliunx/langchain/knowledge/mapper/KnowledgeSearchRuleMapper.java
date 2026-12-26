package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeSearchRuleEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

/**
 * 在已确认归属的知识库中读取调优配置，写入时同步刷新缓存版本。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeSearchRuleMapper extends BaseMapper<KnowledgeSearchRuleEntity> {

    /** 按账号加载本次召回涉及的启用规则，文档被移除时对应规则自动清理。 */
    @Select("""
            <script>
            SELECT r.* FROM knowledge_search_rule r JOIN knowledge_base b ON b.id=r.knowledge_base_id
            WHERE b.owner_account_id=#{owner} AND r.enabled AND b.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
             #{id,typeHandler=com.serliunx.langchain.framework.mybatis.PostgreSqlUuidTypeHandler}
            </foreach>
            ORDER BY r.updated_at DESC,r.id
            </script>
            """)
    List<KnowledgeSearchRuleEntity> enabled(@Param("owner") UUID owner, @Param("ids") List<UUID> ids);

    /** 在规则写事务内锁定知识库并刷新检索版本。 */
    @Update("""
            UPDATE knowledge_base SET search_revision=gen_random_uuid(),updated_at=now()
            WHERE owner_account_id=#{owner} AND id=#{library}
            """)
    int touch(@Param("owner") UUID owner,@Param("library") UUID library);
}
