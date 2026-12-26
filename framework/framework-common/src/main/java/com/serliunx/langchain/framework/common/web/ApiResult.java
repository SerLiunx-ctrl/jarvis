package com.serliunx.langchain.framework.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 定义 REST 接口的统一响应结构。业务码独立于 HTTP 状态，失败时数据字段为 {@code null}。
 *
 * @param data 业务数据
 * @param code 业务响应码，成功固定为 200
 * @param message 响应提示
 * @param <T> 业务数据类型
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "统一接口响应")
public record ApiResult<T>(
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "业务数据，请求失败时为 null", requiredMode = Schema.RequiredMode.REQUIRED) T data,
        @Schema(description = "业务响应码，成功固定为 200，失败按错误原因定义",
                requiredMode = Schema.RequiredMode.REQUIRED) int code,
        @Schema(description = "响应提示", requiredMode = Schema.RequiredMode.REQUIRED) String message) {

    /**
     * 将业务数据和提示封装为业务码固定为 {@code 200} 的成功响应。
     *
     * @param <T> 业务数据类型
     * @param data 成功返回的业务数据
     * @param message 成功提示
     * @return 统一的成功响应
     */
    public static <T> ApiResult<T> success(T data, String message) {
        return new ApiResult<>(data, 200, message);
    }

    /**
     * 将错误码和提示封装为业务数据为 {@code null} 的失败响应。
     *
     * @param code 表示失败原因的业务码
     * @param message 失败提示
     * @return 统一的失败响应
     * @throws NullPointerException 业务码为 {@code null} 时抛出
     */
    public static ApiResult<Void> error(ApiCode code, String message) {
        return new ApiResult<>(null, code.code(), message);
    }
}
