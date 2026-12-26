package com.serliunx.langchain.framework.common.web;

import org.springframework.http.HttpStatus;

/**
 * 封装并校验各列表接口共用的分页参数。
 *
 * @param page 从 1 开始的页码
 * @param size 每页记录数
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    /**
     * 创建分页参数，并校验页码和每页记录数。
     *
     * @param page 从 1 开始的页码
     * @param size 每页记录数，范围为 1 至 {@link #MAX_SIZE}
     * @throws ApiException 页码或每页记录数超出允许范围时抛出
     */
    public PageQuery {
        if (page < DEFAULT_PAGE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "页码必须大于或等于 1");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST,
                    "每页记录数须在 1 至 " + MAX_SIZE + " 之间");
        }
    }
}
