package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 接收新应用的名称及需要绑定的知识库标识。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "创建应用请求")
public record ApplicationCreateRequest(
        @Schema(description = "应用名称，去除首尾空白后须包含 1 至 100 个字符",
                requiredMode = Schema.RequiredMode.REQUIRED) String name,
        @Schema(description = "兼容旧客户端，省略 policy 时按所属账号可用的开放能力绑定并设置建库开关") List<UUID> knowledgeBaseIds,
        @Schema(description = "逐库权限和调用限制，推荐使用") ApplicationPolicy policy) {
}
