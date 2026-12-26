package com.serliunx.langchain.knowledge.index;

/**
 * 表示索引任务从排队到成功发布或失败的阶段。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public enum KnowledgeIndexStage {
    QUEUED,
    PARSING,
    CHUNKING,
    EMBEDDING,
    PUBLISHING,
    COMPLETED,
    FAILED,
    PAUSED,
    CANCELLED
}
