package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.service.TeamDirectoryService;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 提供组织与成员的协作平台接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/collaboration")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "组织与成员")
public class TeamDirectoryController {
    private final TeamDirectoryService service;

    /** 查询我的组织。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询我的组织")
    @GetMapping("/teams")
    public ApiResult<PageResult<Team>> teams(
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.teams(SessionContext.requireAccountId(), name, new PageQuery(page, size)), "查询成功");
    }

    /** 创建组织。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "创建组织")
    @PostMapping("/teams")
    public ApiResult<UUID> createTeam(
            @RequestBody TeamInput input) {
        return ApiResult.success(service.createTeam(SessionContext.requireAccountId(), input), "操作成功");
    }

    /** 重命名组织。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "重命名组织")
    @PutMapping("/teams")
    public ApiResult<Void> renameTeam(
            @RequestBody TeamInput input) {
        service.renameTeam(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 解散组织并收回组织授权。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "解散组织并收回组织授权")
    @DeleteMapping("/teams")
    public ApiResult<Void> deleteTeam(
            @Parameter(description = "组织标识") @RequestParam(name = "teamId") UUID teamId) {
        service.deleteTeam(SessionContext.requireAccountId(), teamId);
        return ApiResult.success(null, "操作成功");
    }

    /** 查询组织部门与用户组。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询组织部门与用户组")
    @GetMapping("/units")
    public ApiResult<PageResult<Unit>> units(
            @Parameter(description = "组织标识") @RequestParam(name = "teamId") UUID teamId,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.units(SessionContext.requireAccountId(), teamId, new PageQuery(page, size)), "查询成功");
    }

    /** 创建部门或用户组。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "创建部门或用户组")
    @PostMapping("/units")
    public ApiResult<UUID> createUnit(
            @RequestBody UnitInput input) {
        return ApiResult.success(service.createUnit(SessionContext.requireAccountId(), input), "操作成功");
    }

    /** 重命名部门或用户组。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "重命名部门或用户组")
    @PutMapping("/units")
    public ApiResult<Void> renameUnit(
            @RequestBody UnitInput input) {
        service.renameUnit(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 删除部门或用户组并收回关联授权。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "删除部门或用户组并收回关联授权")
    @DeleteMapping("/units")
    public ApiResult<Void> deleteUnit(
            @Parameter(description = "组织标识") @RequestParam(name = "teamId") UUID teamId,
            @Parameter(description = "部门或用户组标识") @RequestParam(name = "unitId") UUID unitId) {
        service.deleteUnit(SessionContext.requireAccountId(), teamId, unitId);
        return ApiResult.success(null, "操作成功");
    }

    /** 筛选组织或分组成员。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "筛选组织或分组成员")
    @GetMapping("/members")
    public ApiResult<PageResult<Member>> members(
            @Parameter(description = "组织标识") @RequestParam(name = "teamId") UUID teamId,
            @Parameter(description = "部门或用户组标识") @RequestParam(name = "unitId", required = false) UUID unitId,
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.members(SessionContext.requireAccountId(), teamId, unitId, name, new PageQuery(page, size)), "查询成功");
    }

    /** 按完整用户名加入组织部门或用户组。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "按完整用户名加入组织部门或用户组")
    @PostMapping("/members")
    public ApiResult<Void> join(
            @RequestBody Join input) {
        service.join(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 从组织或分组移除成员。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "从组织或分组移除成员")
    @DeleteMapping("/members")
    public ApiResult<Void> leave(
            @Parameter(description = "组织标识") @RequestParam(name = "teamId") UUID teamId,
            @Parameter(description = "账号标识") @RequestParam(name = "accountId") UUID accountId,
            @Parameter(description = "部门或用户组标识") @RequestParam(name = "unitId", required = false) UUID unitId) {
        service.leave(SessionContext.requireAccountId(), teamId, accountId, unitId);
        return ApiResult.success(null, "操作成功");
    }
}
