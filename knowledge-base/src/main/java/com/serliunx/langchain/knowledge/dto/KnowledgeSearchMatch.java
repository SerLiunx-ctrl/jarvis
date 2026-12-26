package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 表示知识库检索命中的切片及其来源文档。
 *
 * @param chunkId 切片标识
 * @param content 切片正文
 * @param similarity 问题与切片的余弦相似度
 * @param chunkIndex 切片在文档内的序号
 * @param headingPath 切片所属的标题路径，Excel 切片取工作表名称
 * @param documentId 来源文档标识
 * @param fileName 来源文档文件名
 * @param knowledgeBaseId 来源知识库标识
 * @param knowledgeBaseName 来源知识库名称
 * @param pageNumber PDF 原文页码，从 1 开始
 * @param sheetName Excel 工作表名称
 * @param cellRange Excel 单元格范围
 * @param score 综合相关性
 * @param ranks 各路召回名次
 * @param context 前后文
 * @param indexedVersion 命中文档已发布的原件版本
 * @param latestVersion 当前原件版本
 * @param outdated 原件是否已更新或无法确认已发布的版本
 * @param scoreDetails 评分分项，各项相加为最终综合分
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "检索命中的文档切片")
public record KnowledgeSearchMatch(
        @Schema(description = "切片标识") UUID chunkId,
        @Schema(description = "切片正文") String content,
        @Schema(description = "问题向量与切片向量的余弦相似度，未执行向量计算时为 0",
                minimum = "-1", maximum = "1", example = "0.86")
        double similarity,
        @Schema(description = "切片在文档内的序号，从 0 开始") int chunkIndex,
        @Schema(description = "切片所属的标题路径，Excel 切片取工作表名称") String headingPath,
        @Schema(description = "来源文档标识") UUID documentId,
        @Schema(description = "来源文档文件名") String fileName,
        @Schema(description = "来源知识库标识") UUID knowledgeBaseId,
        @Schema(description = "来源知识库名称") String knowledgeBaseName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "PDF 原文页码，从 1 开始", example = "12") Integer pageNumber,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Excel 工作表名称", example = "设备清单") String sheetName,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Excel 单元格范围，使用 A1 表示法", example = "A18:F20") String cellRange,
        @Schema(description = "综合相关性，按此值降序排列", minimum = "0", maximum = "1") double score,
        @Schema(description = "各路命中名次，从 1 开始，未命中的通道省略") Map<String, Integer> ranks,
        @Schema(description = "同文档的前后切片，按序号升序排列，不含当前切片") List<ContextChunk> context,
        @Schema(description = "生成命中切片的原件版本，旧版未知时为空") Integer indexedVersion,
        @Schema(description = "当前最新原件版本") Integer latestVersion,
        @Schema(description = "显示的切片是否属于旧版或版本未知") boolean outdated,
        @Schema(description = "评分来源分解，数值分项相加为最终综合分") ScoreDetails scoreDetails) {

    @Schema(name="SearchScoreDetails",description="各项分值已经包含权重和后续重排系数")
    public record ScoreDetails(
            @Schema(description="向量相似度贡献") double vector,
            @Schema(description="正文覆盖贡献") double keyword,
            @Schema(description="标题覆盖贡献") double title,
            @Schema(description="加权倒数名次融合贡献") double rankFusion,
            @Schema(description="标题命中奖励") double titleBonus,
            @Schema(description="外部重排模型贡献") double model,
            @Schema(description="人工干预增减值") double manual,
            @Schema(description="置顶 PIN 或降权 DEMOTE，无干预为空") String action) {

        /** 按模型重排系数折算原分项。 */
        public ScoreDetails reranked(double value) {
            return new ScoreDetails(vector*.2,keyword*.2,title*.2,rankFusion*.2,titleBonus*.2,value*.8,manual,action);
        }

        /** 保留评分来源，记录人工干预产生的实际增减值。 */
        public ScoreDetails adjusted(double delta,String kind) {
            return new ScoreDetails(vector,keyword,title,rankFusion,titleBonus,model,delta,kind);
        }
    }

    /** 初始化带索引版本号的数据库切片。 */
    public KnowledgeSearchMatch(UUID chunkId, String content, double similarity, int chunkIndex, String headingPath,
                                UUID documentId, String fileName, UUID knowledgeBaseId, String knowledgeBaseName,
                                Integer pageNumber, String sheetName, String cellRange, Integer indexedVersion, Integer latestVersion) {
        this(chunkId, content, similarity, chunkIndex, headingPath, documentId, fileName, knowledgeBaseId,
                knowledgeBaseName, pageNumber, sheetName, cellRange, 0, Map.of(), List.of(),indexedVersion,latestVersion,
                indexedVersion==null || !indexedVersion.equals(latestVersion),null);
    }

    /** 兼容调用方自行创建的未标注版本的检索命中。 */
    public KnowledgeSearchMatch(UUID chunkId, String content, double similarity, int chunkIndex, String headingPath,
                                UUID documentId, String fileName, UUID knowledgeBaseId, String knowledgeBaseName,
                                Integer pageNumber, String sheetName, String cellRange, double score, Map<String,Integer> ranks,
                                List<ContextChunk> context) {
        this(chunkId, content, similarity, chunkIndex, headingPath, documentId, fileName, knowledgeBaseId,
                knowledgeBaseName, pageNumber, sheetName, cellRange, score,ranks,context,null,null,true,null);
    }

    /**
     * 按数据库召回结果初始化待评分切片，保留来源和位置。
     *
     * @param chunkId 切片标识
     * @param content 正文
     * @param similarity 余弦相似度
     * @param chunkIndex 切片序号
     * @param headingPath 标题路径
     * @param documentId 文档标识
     * @param fileName 文件名
     * @param knowledgeBaseId 知识库标识
     * @param knowledgeBaseName 知识库名称
     * @param pageNumber 页码
     * @param sheetName 表名
     * @param cellRange 单元格范围
     */
    public KnowledgeSearchMatch(UUID chunkId, String content, double similarity, int chunkIndex, String headingPath,
                                UUID documentId, String fileName, UUID knowledgeBaseId, String knowledgeBaseName,
                                Integer pageNumber, String sheetName, String cellRange) {
        this(chunkId, content, similarity, chunkIndex, headingPath, documentId, fileName, knowledgeBaseId,
                knowledgeBaseName, pageNumber, sheetName, cellRange, 0, Map.of(), List.of());
    }

    /**
     * 补充融合结果和原文上下文。
     *
     * @param relevance 综合相关性
     * @param positions 本切片参与的召回名次
     * @param neighbours 相邻切片
     * @return 保留原文定位的结果
     */
    public KnowledgeSearchMatch ranked(double relevance, Map<String, Integer> positions, List<ContextChunk> neighbours) {
        return new KnowledgeSearchMatch(chunkId, content, similarity, chunkIndex, headingPath, documentId,
                fileName, knowledgeBaseId, knowledgeBaseName, pageNumber, sheetName, cellRange, relevance, positions, neighbours,
                indexedVersion,latestVersion,outdated,scoreDetails);
    }

    /** 给切片补充分项分数与干预说明。 */
    public KnowledgeSearchMatch explain(ScoreDetails details) {
        return new KnowledgeSearchMatch(chunkId, content, similarity, chunkIndex, headingPath, documentId,
                fileName, knowledgeBaseId, knowledgeBaseName, pageNumber, sheetName, cellRange,score,ranks,context,
                indexedVersion,latestVersion,outdated,details);
    }

    @Schema(description = "同一文档的上下文切片")
    public record ContextChunk(@Schema(description = "切片标识") UUID chunkId,
                               @Schema(description = "从零开始的切片序号") int chunkIndex,
                               @Schema(description = "切片内容") String content,
                               @Schema(description = "标题路径") String headingPath) {
    }
}
