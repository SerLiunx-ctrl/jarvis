package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileVersionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 维护文件替换和回滚时保留的历史对象。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeFileVersionMapper extends BaseMapper<KnowledgeFileVersionEntity> {
}
