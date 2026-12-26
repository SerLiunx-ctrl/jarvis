package com.serliunx.langchain.framework.security.session;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import org.springframework.http.HttpStatus;

/**
 * 表示 Redis 会话存储未能完成签发、读取或撤销操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class SessionStoreUnavailableException extends ApiException {

    public static final String MESSAGE = "登录会话服务暂不可用";

    SessionStoreUnavailableException() {
        this(null);
    }

    SessionStoreUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE, MESSAGE, cause);
    }
}
