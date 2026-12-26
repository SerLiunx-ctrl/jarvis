package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.ApplicationGrantEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 提供应用授权关联的数据读写操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Mapper
public interface ApplicationGrantMapper extends BaseMapper<ApplicationGrantEntity> {
}
