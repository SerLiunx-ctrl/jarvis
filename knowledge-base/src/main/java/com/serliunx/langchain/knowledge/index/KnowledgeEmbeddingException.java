package com.serliunx.langchain.knowledge.index;

/**
 * 表示生成向量失败，并标明索引任务能否重试。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class KnowledgeEmbeddingException extends RuntimeException {

    private final boolean retryable;

    KnowledgeEmbeddingException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    /**
     * 判断失败是否由网络或模型服务的暂时故障引起。
     *
     * @return 可以安排重试时返回 {@code true}
     */
    public boolean isRetryable() {
        return retryable;
    }
}
