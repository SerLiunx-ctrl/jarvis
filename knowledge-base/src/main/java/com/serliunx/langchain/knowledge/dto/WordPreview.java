package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 以段落、标题及表格行的原始顺序返回 Word 正文。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "Word 正文预览")
public record WordPreview(@Schema(description = "文档内容块") List<Block> blocks) {
    @Schema(description = "正文块")
    public record Block(@Schema(description = "段落文字，表格列用制表符分隔") String content,
                        @Schema(description = "标题级别，普通段落为 0") int headingLevel) {
    }
}
