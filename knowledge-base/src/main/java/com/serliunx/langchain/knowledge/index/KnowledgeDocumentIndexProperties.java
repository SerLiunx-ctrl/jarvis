package com.serliunx.langchain.knowledge.index;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

import java.time.Duration;

/**
 * 配置索引任务的轮询、租约、重试、切分和向量请求批次。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@ConfigurationProperties("jarvis.knowledge.index")
record KnowledgeDocumentIndexProperties(
        @DefaultValue("3s") Duration pollInterval,
        @DefaultValue("10m") Duration claimLease,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("2") int maxDocumentsPerPoll,
        @DefaultValue("1200") int chunkSizeCharacters,
        @DefaultValue("180") int chunkOverlapCharacters,
        @DefaultValue("12000") int maxChunksPerDocument,
        @DefaultValue("16") int embeddingBatchSize) {

    KnowledgeDocumentIndexProperties {
        Assert.isTrue(pollInterval.compareTo(Duration.ofMillis(1)) >= 0, "索引轮询间隔须至少为 1 毫秒");
        Assert.isTrue(claimLease.compareTo(Duration.ofSeconds(1)) >= 0, "索引任务租约须至少为 1 秒");
        Assert.isTrue(maxAttempts > 0, "索引最大尝试次数须大于零");
        Assert.isTrue(maxDocumentsPerPoll > 0, "每轮最多处理的文档数须大于零");
        Assert.isTrue(chunkSizeCharacters > 0, "每个文档片段的长度上限须大于零");
        Assert.isTrue(chunkOverlapCharacters >= 0 && chunkOverlapCharacters < chunkSizeCharacters,
                "文档片段的重叠长度须小于片段长度上限");
        Assert.isTrue(maxChunksPerDocument > 0, "单份文档的片段数量上限须大于零");
        Assert.isTrue(embeddingBatchSize > 0, "向量请求批次大小须大于零");
    }
}
