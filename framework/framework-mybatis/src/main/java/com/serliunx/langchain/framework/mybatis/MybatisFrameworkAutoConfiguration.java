package com.serliunx.langchain.framework.mybatis;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusInnerInterceptorAutoConfiguration;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * 为使用 MyBatis-Plus 和 PostgreSQL 驱动的应用自动注册 UUID 映射和数据库分页。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@AutoConfiguration(before = {MybatisPlusAutoConfiguration.class, MybatisPlusInnerInterceptorAutoConfiguration.class})
@ConditionalOnClass(value = MybatisPlusAutoConfiguration.class, name = "org.postgresql.Driver")
public class MybatisFrameworkAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    PostgreSqlUuidTypeHandler postgreSqlUuidTypeHandler() {
        return new PostgreSqlUuidTypeHandler();
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    @ConditionalOnMissingBean(PaginationInnerInterceptor.class)
    PaginationInnerInterceptor postgreSqlPaginationInnerInterceptor() {
        return new PaginationInnerInterceptor(DbType.POSTGRE_SQL);
    }
}
