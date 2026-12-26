package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 接收应用的标识与需要修改的字段。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "修改应用请求")
public record ApplicationUpdateRequest(
        @Schema(description = "应用标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID appId,
        @Schema(description = "新的应用名称，省略时保留当前名称") String name,
        @Schema(description = "新的启用状态，省略时保留当前状态") Boolean enabled,
        @Schema(description = "兼容旧客户端，旧库保留上限内原权限，新增库按账号已开通的开放能力绑定") List<UUID> knowledgeBaseIds,
        @Schema(description = "完整替换逐库权限和调用限制，省略时保留") ApplicationPolicy policy) {
}
