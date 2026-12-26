package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义应用防护、附加密钥、调用跟踪、批量导入与变更订阅的数据契约。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class ApplicationControls {
    private ApplicationControls() {}

    @Schema(name="ApplicationControls",description="应用级来源、检索与逐库文档范围")
    public record Settings(@Schema(description="应用标识") UUID appId,
                           @Schema(description="允许的直接来源 IP 或 CIDR，空数组表示不限制") List<String> networks,
                           @Schema(description="应用默认检索策略，优先级低于请求参数，高于知识库") KnowledgeSearchStrategy strategy,
                           @Schema(description="仅列出限定了文档的已授权知识库，保存时整体替换") List<Scope> scopes) {}

    @Schema(name="ApplicationDocumentScope",description="限制一个已绑定知识库的文档访问范围")
    public record Scope(@Schema(description="知识库标识") UUID knowledgeBaseId,
                        @Schema(description="允许的文档引用标识，空数组禁止全部文档") List<UUID> documentIds) {}

    @Schema(name="ApplicationKeyRequest",description="创建独立的附加密钥")
    public record Issue(@Schema(description="应用标识") UUID appId,
                        @Schema(description="密钥用途，应用内唯一，1 至 60 字") String name,
                        @Schema(description="独立失效时间，为空时只受应用有效期约束") OffsetDateTime expiresAt) {}

    @Schema(name="ApplicationKeySummary",description="附加密钥元数据")
    public record Key(@Schema(description="密钥标识") UUID keyId, @Schema(description="用途") String name,
                      @Schema(description="创建时间") OffsetDateTime createdAt,
                      @Schema(description="独立失效时间") OffsetDateTime expiresAt) {}

    @Schema(name="IssuedApplicationKey",description="仅签发时返回明文")
    public record Issued(@Schema(description="密钥标识") UUID keyId, @Schema(description="密钥明文") String appKey) {}

    @Schema(name="ApplicationTraceStage",description="处理阶段和耗时")
    public record Stage(@Schema(description="阶段") String stage, @Schema(description="毫秒") double elapsedMs) {}

    @Schema(name="ApplicationTrace",description="仅包含本次调用元数据和阶段计时")
    public record Trace(@Schema(description="响应头 X-Request-Id") UUID requestId,
                        @Schema(description="应用标识") UUID appId,
                        @Schema(description="附加密钥标识，主密钥为空") UUID keyId,
                        @Schema(description="操作") String operation, @Schema(description="HTTP 状态") int httpStatus,
                        @Schema(description="是否成功") boolean success, @Schema(description="总耗时，毫秒") long elapsedMs,
                        @Schema(description="检索子请求标识") List<UUID> searchIds,
                        @Schema(description="处理阶段，检索细分计时与请求总计有包含关系") List<Stage> stages,
                        @Schema(description="请求时间") OffsetDateTime createdAt) {}

    @Schema(name="ApplicationDelivery",description="Webhook 事件及最近投递情况")
    public record Delivery(@Schema(description="事件标识") UUID id, @Schema(description="事件名称") String event,
                           @Schema(description="知识库标识") UUID knowledgeBaseId, @Schema(description="文档引用标识") UUID documentId,
                           @Schema(description="本轮尝试次数") int attempts, @Schema(description="是否已送达") boolean delivered,
                           @Schema(description="最近失败原因") String error, @Schema(description="事件时间") OffsetDateTime createdAt,
                           @Schema(description="最近尝试时间") OffsetDateTime lastAttemptAt,
                           @Schema(description="下一次投递时间") OffsetDateTime nextAttemptAt) {}

    @Schema(name="ApplicationDeliveryRetry",description="重新排队指定的失败投递")
    public record Retry(@Schema(description="应用标识") UUID appId, @Schema(description="事件标识") UUID deliveryId) {}

    @Schema(name="OpenImportBatch",description="已写入的所有文档按现有任务队列异步索引")
    public record Batch(@Schema(description="导入批次标识") UUID importId,
                        @Schema(description="知识库标识") UUID knowledgeBaseId,
                        @Schema(description="文档及当前索引进度，按上传顺序返回") List<KnowledgeDocumentResponse> documents) {}

    @Schema(name="OpenDocumentChange",description="已提交的文档变更")
    public record Change(@Schema(description="库内单调递增游标") long cursor,
                         @Schema(description="文档引用标识") UUID documentId,
                         @Schema(description="INSERT 新增、UPDATE 修改、DELETE 移除") String kind,
                         @Schema(description="变更时间") OffsetDateTime changedAt) {}

    @Schema(name="OpenDocumentChangeFeed",description="指定游标之后的变更片段，按游标升序排列")
    public record Feed(@Schema(description="变更事件") List<Change> records,
                       @Schema(description="下一次调用使用的游标") long nextCursor,
                       @Schema(description="是否还有已授权的后续事件") boolean hasMore) {}

    @Schema(name="OpenLibraryHealth",description="按应用可访问的文档统计索引与检索依赖健康度")
    public record Health(@Schema(description="数据库及向量扩展就绪") boolean vectorStore,
                         @Schema(description="向量模型主动检查结果，未请求检查时为空") Boolean embedding,
                         @Schema(description="已发布索引的文档数") long indexed,
                         @Schema(description="等待和处理中的文档数") long pending,
                         @Schema(description="索引失败的文档数") long failed,
                         @Schema(description="API 主版本") String version) {}
}
