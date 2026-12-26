package com.serliunx.langchain.framework.common.web;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 封装列表接口返回的分页记录和总数。
 *
 * @param records 当前页的记录
 * @param page 从 1 开始的当前页码
 * @param size 每页记录数
 * @param total 满足筛选条件的记录总数
 * @param <T> 列表记录类型
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "分页结果")
public record PageResult<T>(
        @Schema(description = "当前页的记录") List<T> records,
        @Schema(description = "当前页码，从 1 开始", example = "1") long page,
        @Schema(description = "每页记录数", example = "20") long size,
        @Schema(description = "满足筛选条件的记录总数") long total) {
}
