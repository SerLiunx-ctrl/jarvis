package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import static com.serliunx.langchain.knowledge.service.KnowledgeSearchService.DEFAULT_TOP_K;
import static com.serliunx.langchain.knowledge.service.KnowledgeSearchService.MAX_QUESTION_LENGTH;
import static com.serliunx.langchain.knowledge.service.KnowledgeSearchService.MAX_TOP_K;

/**
 * 表示知识库检索的目标、输入问题及期望结果数。
 *
 * @param knowledgeBaseId 兼容原单知识库请求的标识
 * @param knowledgeBaseIds 本次检索包含的知识库标识列表
 * @param question 用于检索的问题文本，不能为空且最多包含 1200 个 Unicode 码点
 * @param topK 期望返回的结果数，范围为 1 至 20，省略时使用 5
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Schema(description = "知识库检索请求")
public record KnowledgeSearchRequest(
        @Schema(description = "兼容单库请求的标识，与 knowledgeBaseIds 二选一", format = "uuid", deprecated = true)
        String knowledgeBaseId,
        @Schema(description = "待检索的知识库标识列表，至少包含一项，与 knowledgeBaseId 二选一")
        List<UUID> knowledgeBaseIds,
        @Schema(description = "问题文本，不能为空，最多 " + MAX_QUESTION_LENGTH + " 个 Unicode 码点",
                type = "string", minLength = 1, maxLength = MAX_QUESTION_LENGTH,
                requiredMode = Schema.RequiredMode.REQUIRED) String question,
        @Schema(description = "重排去重后最多返回的结果数，省略时使用 " + DEFAULT_TOP_K,
                type = "integer", format = "int32", minimum = "1", maximum = "" + MAX_TOP_K,
                defaultValue = "" + DEFAULT_TOP_K,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED) Integer topK) {

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static KnowledgeSearchRequest fromJson(@JsonProperty("knowledgeBaseId") String knowledgeBaseId,
                                           @JsonProperty("knowledgeBaseIds") JsonNode knowledgeBaseIds,
                                           @JsonProperty("question") JsonNode question,
                                           @JsonProperty("topK") JsonNode topK) {
        boolean hasQuestion = question != null && !question.isNull();
        if (hasQuestion && !question.isString()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "问题须为字符串");
        }
        boolean hasTopK = topK != null && !topK.isNull();
        if (hasTopK && (!topK.isIntegralNumber() || !topK.canConvertToInt())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "topK 须为整数");
        }
        return new KnowledgeSearchRequest(knowledgeBaseId, parseIds(knowledgeBaseIds), hasQuestion ? question.asString() : null,
                hasTopK ? topK.intValue() : null);
    }

    /**
     * 解析单库或多库检索范围并去除重复标识。
     *
     * @return 至少包含一个知识库标识的列表
     * @throws ApiException 知识库标识缺失或格式不正确时抛出
     */
    public List<UUID> requireKnowledgeBaseIds() {
        if (knowledgeBaseIds == null) {
            return List.of(KnowledgeRequestIds.requireKnowledgeBaseId(knowledgeBaseId));
        }
        if (knowledgeBaseId != null || knowledgeBaseIds.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST,
                    "检索须提供非空 knowledgeBaseIds，或单独提供 knowledgeBaseId");
        }
        return knowledgeBaseIds;
    }

    private static List<UUID> parseIds(JsonNode ids) {
        if (ids == null || ids.isNull()) {
            return null;
        }
        if (!ids.isArray()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "知识库标识列表须为数组");
        }
        var parsed = new LinkedHashSet<UUID>();
        for (JsonNode id : ids) {
            parsed.add(KnowledgeRequestIds.requireKnowledgeBaseId(id.isString() ? id.asString() : null));
        }
        return List.copyOf(parsed);
    }
}
