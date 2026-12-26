package com.serliunx.langchain.knowledge.index;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.StringJoiner;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * 在 Java 浮点数组和 PostgreSQL pgvector 的向量列之间进行转换。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class PgVectorTypeHandler extends BaseTypeHandler<float[]> {

    /**
     * 将向量按 PostgreSQL 向量文本格式绑定到数据库参数。
     *
     * @param statement 待执行的预编译语句
     * @param index 参数位置
     * @param value 非空的向量分量
     * @param jdbcType MyBatis 提供的 JDBC 类型
     * @throws SQLException 无法绑定参数时抛出
     */
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, float[] value, JdbcType jdbcType)
            throws SQLException {
        var literal = new StringJoiner(",", "[", "]");
        for (float component : value) {
            literal.add(Float.toString(component));
        }
        statement.setObject(index, literal.toString(), Types.OTHER);
    }

    /**
     * 从结果集的指定列名读取向量。
     *
     * @param result 查询结果集
     * @param columnName 向量列名
     * @return 向量分量，列为空时返回 {@code null}
     * @throws SQLException 无法读取向量时抛出
     */
    @Override
    public float[] getNullableResult(ResultSet result, String columnName) throws SQLException {
        return parse(result.getString(columnName));
    }

    /**
     * 从结果集的指定列位置读取向量。
     *
     * @param result 查询结果集
     * @param columnIndex 向量列位置
     * @return 向量分量，列为空时返回 {@code null}
     * @throws SQLException 无法读取向量时抛出
     */
    @Override
    public float[] getNullableResult(ResultSet result, int columnIndex) throws SQLException {
        return parse(result.getString(columnIndex));
    }

    /**
     * 从可调用语句的指定输出参数读取向量。
     *
     * @param statement 已执行的可调用语句
     * @param columnIndex 输出参数位置
     * @return 向量分量，参数为空时返回 {@code null}
     * @throws SQLException 无法读取向量时抛出
     */
    @Override
    public float[] getNullableResult(CallableStatement statement, int columnIndex) throws SQLException {
        return parse(statement.getString(columnIndex));
    }

    private static float[] parse(String literal) throws SQLException {
        if (literal == null) {
            return null;
        }
        if (literal.length() < 3 || literal.charAt(0) != '[' || literal.charAt(literal.length() - 1) != ']') {
            throw new SQLException("数据库返回的向量格式无效");
        }
        String[] components = literal.substring(1, literal.length() - 1).split(",", -1);
        var vector = new float[components.length];
        try {
            for (int index = 0; index < components.length; index++) {
                vector[index] = Float.parseFloat(components[index]);
            }
        } catch (NumberFormatException exception) {
            throw new SQLException("数据库返回的向量分量无效", exception);
        }
        return vector;
    }
}
