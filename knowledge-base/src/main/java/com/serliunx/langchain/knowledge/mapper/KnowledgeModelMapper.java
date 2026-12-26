package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeModelEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 提供服务器模型目录的数据访问。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeModelMapper extends BaseMapper<KnowledgeModelEntity> {
}
