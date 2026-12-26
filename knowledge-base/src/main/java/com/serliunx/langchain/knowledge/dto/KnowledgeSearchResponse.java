package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.CacheUse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 返回指定知识库经过融合、重排和去重的检索结果。
 *
 * @param records 命中的切片，知识库没有就绪索引时为空列表
 * @param requestId 请求标识
 * @param elapsedMs 请求总耗时
 * @param cache 缓存访问结果
 * @param libraries 每个知识库的检索状态
 * @param diagnostics 实际召回统计
 * @param trace 改写、融合、重排和上下文阶段的耗时与数量
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库检索结果")
public record KnowledgeSearchResponse(
        @Schema(description = "综合相关性降序排列的切片") List<KnowledgeSearchMatch> records,
        @Schema(description = "每次请求唯一的标识") UUID requestId,
        @Schema(description = "本次检索总耗时，单位毫秒") long elapsedMs,
        @Schema(description = "缓存命中、未命中、跳过或异常") CacheUse cache,
        @Schema(description = "各知识库索引和命中情况") List<Library> libraries,
        @Schema(description = "各路召回统计，命中缓存时展示缓存生成时的统计") List<Diagnostic> diagnostics,
        @Schema(description = "检索过程，命中缓存时展示缓存生成时的阶段耗时") List<Trace> trace) {

    /** 兼容不带额外过程信息的结果。 */
    public KnowledgeSearchResponse(List<KnowledgeSearchMatch> records, UUID requestId, long elapsedMs, CacheUse cache,
                                   List<Library> libraries, List<Diagnostic> diagnostics) {
        this(records,requestId,elapsedMs,cache,libraries,diagnostics,List.of());
    }

    @Schema(description = "检索处理阶段")
    public record Trace(@Schema(description="关联知识库") List<UUID> knowledgeBaseIds,
                        @Schema(description="阶段 REWRITE、FUSION、RERANK 或 CONTEXT") String channel,
                        @Schema(description="模型或算法") String model, @Schema(description="结果数") int count,
                        @Schema(description="耗时毫秒") double elapsedMs,
                        @Schema(description="扩展后的检索问题，不含原始问题") List<String> queries) {}

    @Schema(description = "知识库检索状态")
    public record Library(@Schema(description = "知识库标识") UUID knowledgeBaseId,
                          @Schema(description = "知识库名称") String name,
                          @Schema(description = "HIT 命中、NO_MATCH 未命中、EMPTY 无索引") String status,
                          @Schema(description = "最终命中数") int matches,
                          @Schema(description = "实际检索策略") KnowledgeSearchStrategy strategy) {
    }

    @Schema(description = "单次召回的统计")
    public record Diagnostic(@Schema(description = "共用该通道的知识库") List<UUID> knowledgeBaseIds,
                             @Schema(description = "向量模型") String model,
                             @Schema(description = "索引输入版本") int inputVersion,
                             @Schema(description = "通道，TITLE 标题、BODY 正文、VECTOR 向量") String channel,
                             @Schema(description = "返回候选数") int count,
                             @Schema(description = "召回耗时，毫秒") double elapsedMs,
                             @Schema(description = "本组问题向量生成耗时，共用或未调用时为零") double embeddingMs) {
    }
}
