package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.framework.common.web.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * 描述关系检索路径、冲突证据、健康度指标和人工确认去重请求。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class KnowledgeInsights {
    private KnowledgeInsights() {}

    @Schema(name="InsightOrigin", description="可回查的原文片段")
    public record Origin(
            @Schema(description="文档标识") UUID documentId,
            @Schema(description="原文件名") String fileName,
            @Schema(description="文档版本标识") UUID revision,
            @Schema(description="切片标识") UUID chunkId,
            @Schema(description="从 0 起算的切片序号") int chunkIndex,
            @Schema(description="页码") Integer pageNumber,
            @Schema(description="工作表") String sheetName,
            @Schema(description="单元格范围") String cellRange,
            @Schema(description="原文证据") String quote) {}

    @Schema(name="InsightRelation",description="保留原始关系方向和证据的关系边")
    public record Relation(
            @Schema(description="主体") String source,
            @Schema(description="关系") String predicate,
            @Schema(description="客体") String target,
            @Schema(description="同一关系的出现次数") int mentions,
            @Schema(description="引用原文") Origin evidence) {}

    @Schema(name="InsightPath", description="从命中实体向外扩展得到的一条证据路径")
    public record Chain(
            @Schema(description="路径的实体顺序") List<String> entities,
            @Schema(description="按路径顺序排列的关系，关系本身保留原文方向") List<Relation> relations) {}

    @Schema(name="InsightGraph", description="基于规则抽取图的多跳证据检索")
    public record Graph(
            @Schema(description="已扫描切片数") int scanned,
            @Schema(description="是否达到分析上限") boolean truncated,
            @Schema(description="图中实体数") int entityCount,
            @Schema(description="图中关系数") int relationCount,
            @Schema(description="匹配到的起点") List<String> seeds,
            @Schema(description="证据路径分页") PageResult<Chain> paths) {}

    @Schema(name="InsightHealthCounters", description="按文档与有效索引统计的全库指标")
    public record Counters(
            @Schema(description="全部文档") long documents,
            @Schema(description="可检索文档") long searchable,
            @Schema(description="已过期文档") long expired,
            @Schema(description="尚未生效的文档") long future,
            @Schema(description="索引失败文档") long failed,
            @Schema(description="待处理和索引中的文档") long processing,
            @Schema(description="启用且可检索切片数") long chunks,
            @Schema(description="正文少于 20 个字符的有效切片数") long shortChunks) {}

    @Schema(name="InsightIssue", description="待人工核对的线索，两边的原文均可追溯")
    public record Issue(
            @Schema(description="正文重复、近似正文或潜在冲突") String kind,
            @Schema(description="判定依据") String reason,
            @Schema(description="去重时的正文三元组重叠率，0 到 1") Double similarity,
            @Schema(description="原文一") Origin first,
            @Schema(description="原文二") Origin second) {}

    @Schema(name="InsightHealth", description="全库覆盖率和有限样本的质量分析")
    public record Health(
            @Schema(description="全库指标") Counters metrics,
            @Schema(description="可检索文档数除以全部文档数，0 到 100，空库无值") Double coverage,
            @Schema(description="已分析切片数") int scanned,
            @Schema(description="是否达到分析上限") boolean truncated,
            @Schema(description="疑似重复文档对数") int duplicatePairs,
            @Schema(description="潜在冲突数") int conflicts,
            @Schema(description="待核对线索分页") PageResult<Issue> issues) {}

    @Schema(name="InsightDeduplication", description="核对知识库及证据版本后解除一份重复引用，保留原件")
    public record Deduplicate(
            @Schema(description="知识库标识") UUID knowledgeBaseId,
            @Schema(description="保留的文档标识") UUID keepDocumentId,
            @Schema(description="保留文档的版本标识") UUID keepRevision,
            @Schema(description="待解除文档的版本标识") UUID removeRevision,
            @Schema(description="保留文档的证据切片标识") UUID keepChunkId,
            @Schema(description="解除引用的文档标识") UUID removeDocumentId,
            @Schema(description="待解除文档的证据切片标识") UUID removeChunkId) {}
}
