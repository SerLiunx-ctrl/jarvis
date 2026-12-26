package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.AccountEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 提供账号表的 MyBatis-Plus 数据访问方法。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Mapper
public interface AccountMapper extends BaseMapper<AccountEntity> {
}
