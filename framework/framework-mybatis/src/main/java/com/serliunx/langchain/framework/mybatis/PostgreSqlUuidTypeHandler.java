package com.serliunx.langchain.framework.mybatis;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * 将 Java {@link UUID} 与 PostgreSQL 的原生 UUID 列映射，用于 MyBatis 的参数绑定和结果读取。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@MappedTypes(UUID.class)
public final class PostgreSqlUuidTypeHandler extends BaseTypeHandler<UUID> {

    /**
     * 将非空 UUID 绑定到预编译语句，由 PostgreSQL 驱动识别参数的原生类型。
     *
     * @param statement 待绑定参数的预编译语句
     * @param index 从 1 开始的参数位置
     * @param value 要绑定的 UUID
     * @param jdbcType MyBatis 提供的 JDBC 类型提示
     * @throws SQLException 参数绑定失败时抛出
     */
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, UUID value, JdbcType jdbcType)
            throws SQLException {
        statement.setObject(index, value);
    }

    /**
     * 按列名从结果集当前行读取 UUID。
     *
     * @param result 查询结果集
     * @param columnName 要读取的列名或别名
     * @return 读取到的 UUID，列值为空时返回 {@code null}
     * @throws SQLException 列读取失败或列值无法转换为 UUID 时抛出
     */
    @Override
    public UUID getNullableResult(ResultSet result, String columnName) throws SQLException {
        return result.getObject(columnName, UUID.class);
    }

    /**
     * 按列序号从结果集当前行读取 UUID。
     *
     * @param result 查询结果集
     * @param columnIndex 从 1 开始的列序号
     * @return 读取到的 UUID，列值为空时返回 {@code null}
     * @throws SQLException 列读取失败或列值无法转换为 UUID 时抛出
     */
    @Override
    public UUID getNullableResult(ResultSet result, int columnIndex) throws SQLException {
        return result.getObject(columnIndex, UUID.class);
    }

    /**
     * 从可调用语句指定位置的输出参数读取 UUID。
     *
     * @param statement 已执行的可调用语句
     * @param columnIndex 从 1 开始的输出参数位置
     * @return 读取到的 UUID，输出参数为空时返回 {@code null}
     * @throws SQLException 参数读取失败或参数值无法转换为 UUID 时抛出
     */
    @Override
    public UUID getNullableResult(CallableStatement statement, int columnIndex) throws SQLException {
        return statement.getObject(columnIndex, UUID.class);
    }
}
