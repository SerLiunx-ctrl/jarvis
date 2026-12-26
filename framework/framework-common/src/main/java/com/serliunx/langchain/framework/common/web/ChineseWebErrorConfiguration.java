package com.serliunx.langchain.framework.common.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * 供 Servlet 应用显式导入，启用统一的中文接口异常处理和容器错误响应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Configuration(proxyBeanMethods = false)
@Import({ChineseApiExceptionHandler.class, ChineseErrorController.class})
public class ChineseWebErrorConfiguration {
}
