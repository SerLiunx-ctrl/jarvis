package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.AccountSession;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.AccountSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供本人会话管理和超级管理员会话清退接口，按账号隔离并记录撤销操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@Tag(name = "登录会话")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "401", description = "登录会话无效或已过期")
@ApiResponse(responseCode = "403", description = "账号已停用或无权管理指定账号")
@ApiResponse(responseCode = "503", description = "会话服务暂不可用")
public class AccountSessionController {

    private final AccountSessionService sessions;
    private final AccessPolicyService access;

    AccountSessionController(AccountSessionService sessions, AccessPolicyService access) {
        this.sessions = sessions;
        this.access = access;
    }

    /** 分页查看本人的有效会话。 */
    @GetMapping("/api/account/sessions")
    @Operation(summary = "查询我的登录会话")
    public ApiResult<PageResult<AccountSession>> mine(
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页记录数，最多 100") @RequestParam(name = "size", defaultValue = "20") int size) {
        return list(SessionContext.requireAccountId(), page, size);
    }

    /** 撤销属于当前登录账号的指定会话。 */
    @DeleteMapping("/api/account/sessions")
    @Operation(summary = "撤销我的指定会话")
    public ApiResult<Void> revokeMine(@Parameter(description = "会话标识") @RequestParam("sessionId") UUID sessionId) {
        return revoke(SessionContext.requireAccountId(), sessionId);
    }

    /** 撤销本人全部会话，包括当前登录。 */
    @DeleteMapping("/api/account/sessions/all")
    @Operation(summary = "退出我的所有登录")
    public ApiResult<Void> revokeAllMine() {
        return revokeAll(SessionContext.requireAccountId());
    }

    /** 管理员查询指定账号的会话，仅返回标识和有效时间。 */
    @GetMapping("/api/admin/sessions")
    @Operation(summary = "超级管理员查询指定账号的登录会话")
    public ApiResult<PageResult<AccountSession>> adminList(
            @Parameter(description = "账号标识") @RequestParam("accountId") UUID accountId,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页记录数，最多 100") @RequestParam(name = "size", defaultValue = "20") int size) {
        return list(accountId, page, size);
    }

    /** 管理员撤销指定账号下的一条会话。 */
    @DeleteMapping("/api/admin/sessions")
    @Operation(summary = "超级管理员撤销指定登录会话")
    public ApiResult<Void> adminRevoke(@Parameter(description = "账号标识") @RequestParam("accountId") UUID accountId,
                                       @Parameter(description = "会话标识") @RequestParam("sessionId") UUID sessionId) {
        return revoke(accountId, sessionId);
    }

    /** 管理员撤销指定账号下的所有会话。 */
    @DeleteMapping("/api/admin/sessions/all")
    @Operation(summary = "超级管理员清退指定账号的所有登录")
    public ApiResult<Void> adminRevokeAll(@Parameter(description = "账号标识") @RequestParam("accountId") UUID accountId) {
        return revokeAll(accountId);
    }

    private ApiResult<PageResult<AccountSession>> list(UUID accountId, int page, int size) {
        return ApiResult.success(sessions.list(accountId, SessionContext.requireSessionId(),
                new PageQuery(page, size)), "查询成功");
    }

    private ApiResult<Void> revoke(UUID accountId, UUID sessionId) {
        sessions.revoke(accountId, sessionId);
        access.audit(SessionContext.requireAccountId(), "session.revoke", accountId.toString(), "撤销指定会话");
        return ApiResult.success(null, "指定会话已撤销");
    }

    private ApiResult<Void> revokeAll(UUID accountId) {
        sessions.revokeAll(accountId);
        access.audit(SessionContext.requireAccountId(), "session.revokeAll", accountId.toString(), "撤销全部会话");
        return ApiResult.success(null, "全部会话已撤销");
    }
}
