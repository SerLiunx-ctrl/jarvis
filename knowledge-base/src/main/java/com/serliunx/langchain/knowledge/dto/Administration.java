package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 封装管理中心和个人用量的接口结构。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class Administration {
    private Administration() {}

    @Schema(description = "账号权限与额度明细")
    public record Detail(
            @Schema(description = "账号标识") UUID accountId,
            @Schema(description = "用户名") String username,
            @Schema(description = "是否启用") boolean enabled,
            @Schema(description = "注册时间") OffsetDateTime createdAt,
            @Schema(description = "上次登录时间") OffsetDateTime lastLoginAt,
            @Schema(description = "策略版本") long policyVersion,
            @Schema(description = "是否具有管理员角色") boolean admin,
            @Schema(description = "角色标识") List<UUID> roleIds,
            @Schema(description = "角色名称") List<String> roles,
            @Schema(description = "额度模板标识") UUID templateId,
            @Schema(description = "额度模板名称") String templateName,
            @Schema(description = "单独授予") List<String> allow,
            @Schema(description = "单独拒绝") List<String> deny,
            @Schema(description = "生效权限") List<String> permissions,
            @Schema(description = "账号额度覆盖") Map<String, Long> overrides,
            @Schema(description = "生效额度，负一不限，零禁止") Map<String, Long> limits,
            @Schema(description = "当前使用量，列表仅含存储量") Map<String, Long> usage) {}

    @Schema(description = "完整替换账号授权及额度")
    public record Assignment(
            @Schema(description = "目标账号") UUID accountId,
            @Schema(description = "上次读取的策略版本") Long policyVersion,
            @Schema(description = "是否启用") Boolean enabled,
            @Schema(description = "角色标识，至少一个") List<UUID> roleIds,
            @Schema(description = "额度模板") UUID templateId,
            @Schema(description = "例外授权") List<String> allow,
            @Schema(description = "例外禁止") List<String> deny,
            @Schema(description = "需覆盖的额度，缺省继承") Map<String, Long> overrides) {}

    @Schema(description = "可分配权限")
    public record Permission(
            @Schema(description = "权限编码") String code,
            @Schema(description = "名称") String name,
            @Schema(description = "权限分组") String group,
            @Schema(description = "作用") String description) {}

    @Schema(description = "角色配置")
    public record Role(
            @Schema(description = "角色标识") UUID id,
            @Schema(description = "名称") String name,
            @Schema(description = "角色说明") String description,
            @Schema(description = "内置角色") boolean system,
            @Schema(description = "权限清单") List<String> permissions,
            @Schema(description = "成员数") long members,
            @Schema(description = "内置编码") String code) {}

    @Schema(description = "额度模板")
    public record Template(
            @Schema(description = "模板标识") UUID id,
            @Schema(description = "名称") String name,
            @Schema(description = "模板说明") String description,
            @Schema(description = "内置模板") boolean system,
            @Schema(description = "各项上限，负一不限，零禁止") Map<String, Long> limits,
            @Schema(description = "应用账号数") long members,
            @Schema(description = "内置编码") String code) {}

    @Schema(description = "角色编辑参数")
    public record RoleInput(
            @Schema(description = "修改时必填") UUID id,
            @Schema(description = "角色名称") String name,
            @Schema(description = "角色说明") String description,
            @Schema(description = "完整权限清单") List<String> permissions) {}

    @Schema(description = "额度模板编辑参数")
    public record TemplateInput(
            @Schema(description = "修改时必填") UUID id,
            @Schema(description = "模板名称") String name,
            @Schema(description = "模板说明") String description,
            @Schema(description = "完整上限清单，负一不限，零禁止") Map<String, Long> limits) {}

    @Schema(description = "操作日志")
    public record Log(
            @Schema(description = "日志标识") UUID id,
            @Schema(description = "操作账号") String operator,
            @Schema(description = "操作类型") String action,
            @Schema(description = "目标标识") String target,
            @Schema(description = "变更摘要") String detail,
            @Schema(description = "发生时间") OffsetDateTime createdAt) {}

    @Schema(description = "集群资源占用")
    public record Monitor(
            @Schema(description = "注册账号") long accounts,
            @Schema(description = "启用账号") long enabledAccounts,
            @Schema(description = "存储字节数") long storageBytes,
            @Schema(description = "执行中检索") long activeSearches,
            @Schema(description = "执行中索引") long activeIndexes,
            @Schema(description = "排队任务") long queued,
            @Schema(description = "检索总上限") long searchLimit,
            @Schema(description = "索引总上限") long indexLimit,
            @Schema(description = "模型总上限") long modelLimit,
            @Schema(description = "模型调用数") long activeModels) {}
}
