package com.serliunx.langchain.knowledge.source;

/**
 * 只携带可对外显示的同步失败原因，防止上游异常中的凭据或响应正文外泄。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class SourceFailure extends RuntimeException {
    SourceFailure(String message) {
        super(message);
    }
}
