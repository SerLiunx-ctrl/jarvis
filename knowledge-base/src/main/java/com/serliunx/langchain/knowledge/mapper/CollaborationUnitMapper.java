package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.CollaborationUnitEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 提供组织的部门或用户组的持久化操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface CollaborationUnitMapper extends BaseMapper<CollaborationUnitEntity> {
}
