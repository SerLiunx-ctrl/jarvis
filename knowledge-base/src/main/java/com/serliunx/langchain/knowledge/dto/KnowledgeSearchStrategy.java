package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.Objects;

import static com.serliunx.langchain.knowledge.service.KnowledgeSearchService.DEFAULT_TOP_K;
import static com.serliunx.langchain.knowledge.service.KnowledgeSearchService.MAX_TOP_K;

/**
 * 定义全局、知识库与单次请求共享的检索选项。空字段从上一级继承。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@ConfigurationProperties("jarvis.knowledge.search")
@Schema(description = "检索策略，未传字段依次继承知识库配置、全局配置")
public record KnowledgeSearchStrategy(
        @Schema(description = "检索模式，混合、仅向量或仅关键词", implementation = Mode.class) Mode mode,
        @Schema(description = "返回上限，多库未指定时取各库上限的最大值，各库仍受自身上限约束", type = "integer", minimum = "1", maximum = "20") Integer topK,
        @Schema(description = "最低综合相关性，含边界", minimum = "0", maximum = "1") Double minScore,
        @Schema(description = "向量召回权重，0 至 100") Double vectorWeight,
        @Schema(description = "正文关键词召回权重，0 至 100") Double keywordWeight,
        @Schema(description = "标题召回权重，0 至 100") Double titleWeight,
        @Schema(description = "本地重排模型，LOCAL 结合查询词覆盖率，RRF 仅使用加权倒数排名", implementation = RerankModel.class) RerankModel rerankModel,
        @Schema(description = "同文档前后各扩展的切片数", type = "integer", minimum = "0", maximum = "5") Integer contextWindow,
        @Schema(description = "是否移除同章节重复及相邻高度重叠切片") Boolean deduplicate) {

    public static final KnowledgeSearchStrategy DEFAULT = new KnowledgeSearchStrategy(
            Mode.HYBRID, DEFAULT_TOP_K, 0d, 1d, 1d, 1d, RerankModel.LOCAL, 0, true);

    public enum Mode { HYBRID, VECTOR, KEYWORD }
    public enum RerankModel { LOCAL, RRF }

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static KnowledgeSearchStrategy fromJson(@JsonProperty("mode") String mode,
                                             @JsonProperty("topK") JsonNode topK,
                                             @JsonProperty("minScore") Double minScore,
                                             @JsonProperty("vectorWeight") Double vectorWeight,
                                             @JsonProperty("keywordWeight") Double keywordWeight,
                                             @JsonProperty("titleWeight") Double titleWeight,
                                             @JsonProperty("rerankModel") String rerankModel,
                                             @JsonProperty("contextWindow") JsonNode contextWindow,
                                             @JsonProperty("deduplicate") Boolean deduplicate) {
        return new KnowledgeSearchStrategy(option(Mode.class, mode, "检索模式"), integer(topK, "topK"), minScore,
                vectorWeight, keywordWeight, titleWeight, option(RerankModel.class, rerankModel, "重排模型"),
                integer(contextWindow, "上下文窗口"), deduplicate);
    }

    private static <E extends Enum<E>> E option(Class<E> type, String value, String field) {
        try {
            return value == null ? null : Enum.valueOf(type, value);
        } catch (IllegalArgumentException ex) {
            throw invalid(field + "无效");
        }
    }

    private static Integer integer(JsonNode value, String field) {
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt()) throw invalid(field + "须为整数");
        return value.intValue();
    }

    /**
     * 使用已配置的选项逐项覆盖本级取值，并校验所有生效参数。
     *
     * @param override 更高优先级的策略，可为空
     * @param limit 旧版请求中的返回上限，优先于策略中的值
     * @return 已解析的完整策略
     * @throws ApiException 参数越界或所有可用召回权重均为零时抛出
     */
    public KnowledgeSearchStrategy resolve(KnowledgeSearchStrategy override, Integer limit) {
        var s = override == null ? this : override;
        var result = new KnowledgeSearchStrategy(Objects.requireNonNullElse(s.mode, mode),
                limit != null ? limit : Objects.requireNonNullElse(s.topK, topK),
                Objects.requireNonNullElse(s.minScore, minScore), Objects.requireNonNullElse(s.vectorWeight, vectorWeight),
                Objects.requireNonNullElse(s.keywordWeight, keywordWeight), Objects.requireNonNullElse(s.titleWeight, titleWeight),
                Objects.requireNonNullElse(s.rerankModel, rerankModel), Objects.requireNonNullElse(s.contextWindow, contextWindow),
                Objects.requireNonNullElse(s.deduplicate, deduplicate));
        result.validate();
        return result;
    }

    private void validate() {
        if (topK < 1 || topK > MAX_TOP_K) {
            throw invalid("检索条数须在 1 至 " + MAX_TOP_K + " 之间");
        }
        if (!(minScore >= 0 && minScore <= 1) || contextWindow < 0 || contextWindow > 5) {
            throw invalid("最低相关性须在 0 至 1 之间，前后各可扩展 0 至 5 个切片");
        }
        for (double weight : new double[]{vectorWeight, keywordWeight, titleWeight}) {
            if (!(weight >= 0 && weight <= 100)) {
                throw invalid("各路召回权重须在 0 至 100 之间");
            }
        }
        if ((mode == Mode.KEYWORD || vectorWeight == 0) && (mode == Mode.VECTOR || keywordWeight + titleWeight == 0)) {
            throw invalid("当前模式至少需要一路权重大于零的召回");
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }
}
