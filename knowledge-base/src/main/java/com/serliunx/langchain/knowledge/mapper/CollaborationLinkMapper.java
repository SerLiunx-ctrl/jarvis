package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.CollaborationLinkEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 提供只读分享链接及经过摘要处理的凭证的持久化操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface CollaborationLinkMapper extends BaseMapper<CollaborationLinkEntity> {
}
