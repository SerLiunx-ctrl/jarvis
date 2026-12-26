package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.Administration.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;
import java.util.List;
import com.serliunx.langchain.knowledge.service.AdministrationService;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 提供个人权限、系统授权、资源监控和策略审计接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name = "账号权限与配额", description = "个人账号可查询自身权限，管理端仅限超级管理员。")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AdministrationController {
    private final AdministrationService service;

    /** 查看个人权限及用量。 */
    @Operation(summary = "查看个人权限及用量")
    @GetMapping("/account/access")
    public ApiResult<Detail> personal() {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.personal(actor), "查询成功");
    }

    /** 筛选账号。 */
    @Operation(summary = "筛选账号")
    @GetMapping("/admin/accounts")
    public ApiResult<PageResult<Detail>> accounts(
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100") @RequestParam(name = "size", defaultValue = "20") int size,
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "启用状态") @RequestParam(name = "enabled", required = false) Boolean enabled,
            @Parameter(description = "角色标识") @RequestParam(name = "roleId", required = false) UUID roleId,
            @Parameter(description = "模板标识") @RequestParam(name = "templateId", required = false) UUID templateId) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.accounts(actor, new PageQuery(page, size), name, enabled, roleId, templateId), "查询成功");
    }

    /** 查看账号权限和用量。 */
    @Operation(summary = "查看账号权限和用量")
    @GetMapping("/admin/accounts/detail")
    public ApiResult<Detail> detail(
            @Parameter(description = "账号标识") @RequestParam(name = "accountId") UUID accountId) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.detail(actor, accountId), "查询成功");
    }

    /** 保存账号权限与额度。 */
    @Operation(summary = "保存账号权限与额度")
    @PutMapping("/admin/accounts")
    public ApiResult<Void> assign(
            @RequestBody Assignment body) {
        UUID actor = SessionContext.requireAccountId();
        service.assign(actor, body);
        return ApiResult.success(null, "操作成功");
    }

    /** 读取可分配权限目录。 */
    @Operation(summary = "读取可分配权限目录")
    @GetMapping("/admin/permissions")
    public ApiResult<List<Permission>> permissions() {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.permissions(actor), "查询成功");
    }

    /** 查询角色。 */
    @Operation(summary = "查询角色")
    @GetMapping("/admin/roles")
    public ApiResult<PageResult<Role>> roles(
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100") @RequestParam(name = "size", defaultValue = "20") int size,
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.roles(actor, new PageQuery(page, size), name), "查询成功");
    }

    /** 创建角色。 */
    @Operation(summary = "创建角色")
    @PostMapping("/admin/roles")
    public ApiResult<Role> createRole(
            @RequestBody RoleInput body) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.createRole(actor, body), "操作成功");
    }

    /** 修改角色。 */
    @Operation(summary = "修改角色")
    @PutMapping("/admin/roles")
    public ApiResult<Role> updateRole(
            @RequestBody RoleInput body) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.updateRole(actor, body), "操作成功");
    }

    /** 删除未使用的自定义角色。 */
    @Operation(summary = "删除未使用的自定义角色")
    @DeleteMapping("/admin/roles")
    public ApiResult<Void> deleteRole(
            @Parameter(description = "角色标识") @RequestParam(name = "roleId") UUID roleId) {
        UUID actor = SessionContext.requireAccountId();
        service.deleteRole(actor, roleId);
        return ApiResult.success(null, "操作成功");
    }

    /** 查询额度模板。 */
    @Operation(summary = "查询额度模板")
    @GetMapping("/admin/templates")
    public ApiResult<PageResult<Template>> templates(
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100") @RequestParam(name = "size", defaultValue = "20") int size,
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.templates(actor, new PageQuery(page, size), name), "查询成功");
    }

    /** 创建额度模板。 */
    @Operation(summary = "创建额度模板")
    @PostMapping("/admin/templates")
    public ApiResult<Template> createTemplate(
            @RequestBody TemplateInput body) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.createTemplate(actor, body), "操作成功");
    }

    /** 修改额度模板。 */
    @Operation(summary = "修改额度模板")
    @PutMapping("/admin/templates")
    public ApiResult<Template> updateTemplate(
            @RequestBody TemplateInput body) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.updateTemplate(actor, body), "操作成功");
    }

    /** 删除未使用的自定义额度模板。 */
    @Operation(summary = "删除未使用的自定义额度模板")
    @DeleteMapping("/admin/templates")
    public ApiResult<Void> deleteTemplate(
            @Parameter(description = "模板标识") @RequestParam(name = "templateId") UUID templateId) {
        UUID actor = SessionContext.requireAccountId();
        service.deleteTemplate(actor, templateId);
        return ApiResult.success(null, "操作成功");
    }

    /** 筛选操作日志。 */
    @Operation(summary = "筛选操作日志")
    @GetMapping("/admin/logs")
    public ApiResult<PageResult<Log>> logs(
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100") @RequestParam(name = "size", defaultValue = "20") int size,
            @Parameter(description = "操作人") @RequestParam(name = "operator", required = false) String operator,
            @Parameter(description = "操作类型") @RequestParam(name = "action", required = false) String action,
            @Parameter(description = "目标标识") @RequestParam(name = "target", required = false) String target) {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.logs(actor, new PageQuery(page, size), operator, action, target), "查询成功");
    }

    /** 查看集群资源用量。 */
    @Operation(summary = "查看集群资源用量")
    @GetMapping("/admin/monitor")
    public ApiResult<Monitor> monitor() {
        UUID actor = SessionContext.requireAccountId();
        return ApiResult.success(service.monitor(actor), "查询成功");
    }

    /** 校准资源用量。 */
    @Operation(summary = "校准资源用量")
    @PostMapping("/admin/reconcile")
    public ApiResult<Void> reconcile() {
        UUID actor = SessionContext.requireAccountId();
        service.reconcile(actor);
        return ApiResult.success(null, "操作成功");
    }
}
