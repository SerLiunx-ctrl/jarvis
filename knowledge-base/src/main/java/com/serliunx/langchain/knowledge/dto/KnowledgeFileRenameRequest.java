package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * 表示更改账号文件名称的请求。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "文件重命名请求")
public record KnowledgeFileRenameRequest(
        @Schema(description = "文件标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID fileId,
        @Schema(description = "新的文件名，可包含扩展名", requiredMode = Schema.RequiredMode.REQUIRED) String fileName) {
}
