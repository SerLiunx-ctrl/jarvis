package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义检索评测集、对比方案、逐题结果和运行报告。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "按账号管理的检索评测集")
public record KnowledgeSearchEvaluation(
        @Schema(description = "评测集标识，创建时省略，更新时传入") UUID evaluationId,
        @Schema(description = "评测集名称，最多 100 字") String name,
        @Schema(description = "含预期来源的测试问题，1 至 100 题") List<Sample> samples,
        @Schema(description = "最近更新时间", accessMode = Schema.AccessMode.READ_ONLY) OffsetDateTime updatedAt) {

    @Schema(description = "测试问题，预期文档和切片至少提供一项")
    public record Sample(@Schema(description = "检索问题") String question,
                         @Schema(description = "预期文档标识，任一切片命中即算该文档命中") List<UUID> documentIds,
                         @Schema(description = "预期切片标识，精确匹配") List<UUID> chunkIds) {
    }

    @Schema(description = "批量运行请求")
    public record Run(@Schema(description = "评测集标识") UUID evaluationId,
                      @Schema(description = "用于比较的方案，1 至 4 组") List<Plan> plans) {
    }

    @Schema(description = "检索评测方案")
    public record Plan(@Schema(description = "方案名") String name,
                       @Schema(description = "参与检索的知识库") List<UUID> knowledgeBaseIds,
                       @Schema(description = "临时覆盖检索策略，留空使用各库配置") KnowledgeSearchStrategy strategy,
                       @Schema(description = "本次评测的文档筛选") KnowledgeSearchFilters filters) {
    }

    @Schema(description = "逐题实测明细")
    public record Outcome(@Schema(description = "问题") String question,
                          @Schema(description = "首个正确结果的名次，未命中时为空") Integer firstRank,
                          @Schema(description = "命中预期目标的比例") double recall,
                          @Schema(description = "检索耗时，毫秒") long elapsedMs,
                          @Schema(description = "依次返回的文档及切片") List<Hit> hits) {
    }

    @Schema(description = "实测来源，不保存正文")
    public record Hit(@Schema(description = "知识库标识") UUID knowledgeBaseId,
                      @Schema(description = "文档标识") UUID documentId,
                      @Schema(description = "文件名") String fileName,
                      @Schema(description = "切片标识") UUID chunkId,
                      @Schema(description = "切片序号") int chunkIndex,
                      @Schema(description = "是否匹配预期文档或切片") boolean expected) {
    }

    @Schema(description = "方案评测指标")
    public record Result(@Schema(description = "执行方案") Plan plan,
                         @Schema(description = "实际使用的每库策略") List<KnowledgeSearchSettings> settings,
                         @Schema(description = "至少命中一个预期目标的问题比例") double hitAtK,
                         @Schema(description = "各问题预期目标召回率的算术平均值") double recallAtK,
                         @Schema(description = "首个正确结果的名次倒数均值，未命中取零") double mrr,
                         @Schema(description = "每题平均检索耗时，毫秒") double averageMs,
                         @Schema(description = "每题耗时第 95 百分位，毫秒") long p95Ms,
                         @Schema(description = "各题命中详情") List<Outcome> outcomes) {
    }

    @Schema(description = "历史运行报告")
    public record Report(@Schema(description = "运行标识") UUID runId,
                         @Schema(description = "评测集标识") UUID evaluationId,
                         @Schema(description = "运行完成时间") OffsetDateTime createdAt,
                         @Schema(description = "方案对比结果") List<Result> results) {
    }
}
