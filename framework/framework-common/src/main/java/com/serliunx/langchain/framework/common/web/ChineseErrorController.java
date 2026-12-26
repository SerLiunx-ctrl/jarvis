package com.serliunx.langchain.framework.common.web;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 处理 Servlet 容器转发的错误并返回统一的中文 JSON 响应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Hidden
@RestController
class ChineseErrorController implements ErrorController {

    private final ChineseApiExceptionHandler exceptionHandler;

    ChineseErrorController(ChineseApiExceptionHandler exceptionHandler) {
        this.exceptionHandler = exceptionHandler;
    }

    @RequestMapping("${spring.web.error.path:${error.path:/error}}")
    void handleError(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer errorStatus
                ? errorStatus : HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        exceptionHandler.writeError(response, status, CommonApiCode.forHttpStatus(status),
                ChineseApiExceptionHandler.title(status));
    }
}
