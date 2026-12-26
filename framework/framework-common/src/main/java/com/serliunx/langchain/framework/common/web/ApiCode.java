package com.serliunx.langchain.framework.common.web;

/**
 * 定义接口业务码。各业务模块可以实现此接口，以便在统一响应中返回自己的错误码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public interface ApiCode {

    /**
     * 提供写入统一接口响应的业务码。
     *
     * @return 表示当前业务结果的整数编码
     */
    int code();
}
