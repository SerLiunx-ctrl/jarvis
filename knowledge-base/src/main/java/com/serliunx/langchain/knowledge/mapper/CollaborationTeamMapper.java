package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.CollaborationTeamEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 提供协作组织及创建账号的持久化操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface CollaborationTeamMapper extends BaseMapper<CollaborationTeamEntity> {
}
