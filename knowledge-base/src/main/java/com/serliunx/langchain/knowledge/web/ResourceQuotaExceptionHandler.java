package com.serliunx.langchain.knowledge.web;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.service.ResourceQuotaCode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 将数据库事务中的资源超限转换为统一响应，其他数据访问错误继续交给默认处理器。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestControllerAdvice
class ResourceQuotaExceptionHandler {

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ApiResult<Void> resolve(RuntimeException exception, HttpServletResponse response) {
        var failure = ResourceQuotaCode.detect(exception);
        if (failure == null) throw exception;
        response.setStatus(failure.getStatusCode().value());
        return ApiResult.error(failure.apiCode(), failure.getReason());
    }
}
