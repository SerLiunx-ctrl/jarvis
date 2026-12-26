package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * 表示将已有账号文件加入知识库所需的标识和索引切片参数。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "知识库添加已有文件请求")
public record KnowledgeDocumentLinkRequest(
        @Schema(description = "知识库标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID knowledgeBaseId,
        @Schema(description = "账号文件标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID fileId,
        @Schema(description = "每个切片的最大码点数，省略时继承知识库设置", minimum = "1") Integer chunkSizeCharacters,
        @Schema(description = "相邻切片的重叠码点数，省略时继承知识库设置", minimum = "0") Integer chunkOverlapCharacters) {

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    static KnowledgeDocumentLinkRequest fromJson(@JsonProperty("knowledgeBaseId") UUID knowledgeBaseId,
                                                @JsonProperty("fileId") UUID fileId,
                                                @JsonProperty("chunkSizeCharacters") JsonNode chunkSizeCharacters,
                                                @JsonProperty("chunkOverlapCharacters") JsonNode chunkOverlapCharacters) {
        return new KnowledgeDocumentLinkRequest(knowledgeBaseId, fileId, integer(chunkSizeCharacters, "切片长度"),
                integer(chunkOverlapCharacters, "切片重叠长度"));
    }

    private static Integer integer(JsonNode node, String label) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, label + "须为整数");
        }
        return node.intValue();
    }
}
