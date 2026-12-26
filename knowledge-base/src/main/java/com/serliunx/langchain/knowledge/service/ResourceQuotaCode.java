package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiCode;
import com.serliunx.langchain.framework.common.web.ApiException;
import org.springframework.http.HttpStatus;

import java.sql.SQLException;

/**
 * 定义账号资源额度不足的业务码，与 V23 中的 PostgreSQL 自定义错误状态一一对应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public enum ResourceQuotaCode implements ApiCode {
    LIBRARIES(8101, "知识库数量已达账号上限"),
    FILES(8102, "原文件数量已达账号上限"),
    FILE_BYTES(8103, HttpStatus.PAYLOAD_TOO_LARGE, "文件大小超过账号单文件上限"),
    STORAGE(8104, "剩余存储空间不足，原文件和历史版本共用存储额度"),
    CHUNKS(8105, "切片数量超过账号上限，请减少切片或联系管理员"),
    TASKS(8106, "待处理和执行中的索引任务过多，请稍后再试"),
    APPLICATIONS(8107, "应用数量已达账号上限"),
    SOURCES(8108, "数据源数量已达账号上限"),
    SEARCHES(8109, HttpStatus.TOO_MANY_REQUESTS, "今日检索次数已达账号上限"),
    OCR(8110, HttpStatus.TOO_MANY_REQUESTS, "今日 OCR 识别页数已达账号上限");

    private final int code;
    private final HttpStatus status;
    private final String message;

    ResourceQuotaCode(int code, String message) {
        this(code, HttpStatus.CONFLICT, message);
    }

    ResourceQuotaCode(int code, HttpStatus status, String message) {
        this.code = code;
        this.status = status;
        this.message = message;
    }

    /** 返回独立于 HTTP 状态的资源业务码。 */
    @Override
    public int code() {
        return code;
    }

    /** 构造可以向用户展示的额度异常。 */
    public ApiException failure() {
        return new ApiException(status, this, message);
    }

    /** 在 JDBC、MyBatis 和事务异常链中识别业务拒绝，未知异常返回空值，禁止透传数据库信息。 */
    public static ApiException detect(Throwable failure) {
        for (Throwable error = failure; error != null; error = error.getCause()) {
            if (error instanceof ApiException api) return api;
            if (error instanceof SQLException sql) {
                for (var resource : values()) {
                    if (("P" + resource.code).equals(sql.getSQLState())) return resource.failure();
                }
            }
        }
        return null;
    }
}
