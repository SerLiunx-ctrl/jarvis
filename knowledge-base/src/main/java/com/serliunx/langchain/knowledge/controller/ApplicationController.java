package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.ApplicationCall;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy;
import com.serliunx.langchain.knowledge.service.ApplicationCallService;
import com.serliunx.langchain.knowledge.dto.ApplicationCreateRequest;
import com.serliunx.langchain.knowledge.dto.ApplicationCredentialsResponse;
import com.serliunx.langchain.knowledge.dto.ApplicationKeyRotationRequest;
import com.serliunx.langchain.knowledge.dto.ApplicationResponse;
import com.serliunx.langchain.knowledge.dto.ApplicationUpdateRequest;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 提供已登录账号管理所属应用、授权关系和访问密钥的接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@RestController
@RequirePermission("application:manage")
@RequestMapping(path = "/api/applications", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "应用管理")
@SecurityRequirement(name = "bearerAuth")
public class ApplicationController {

    private final ApplicationService applicationService;
    private final ApplicationCallService calls;

    /**
     * 创建负责应用管理接口的控制器。
     *
     * @param applicationService 用于管理账号所属应用的服务
     * @param calls 查询账号下的调用历史
     */
    public ApplicationController(ApplicationService applicationService, ApplicationCallService calls) {
        this.calls = calls;
        this.applicationService = applicationService;
    }

    /** 按当前账号归属返回一个应用的完整权限设置。 */
    @GetMapping("/policy")
    @Operation(summary = "查询应用权限和调用限制")
    public ApiResult<ApplicationPolicy> policy(@Parameter(description = "应用标识") @RequestParam("appId") UUID appId) {
        return ApiResult.success(applicationService.policy(SessionContext.requireAccountId(), appId), "查询成功");
    }

    /** 分页返回当前账号下按应用或知识库筛选的脱敏调用记录。 */
    @GetMapping("/calls")
    @Operation(summary = "查询应用调用记录", description = "每个已认证的 HTTP 请求记一条，包含限流记录，保留 32 天。")
    public ApiResult<PageResult<ApplicationCall>> calls(
            @Parameter(description = "应用标识") @RequestParam(name = "appId", required = false) UUID appId,
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId", required = false) UUID knowledgeBaseId,
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100 条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(calls.calls(SessionContext.requireAccountId(), appId, knowledgeBaseId,
                new PageQuery(page, size)), "查询成功");
    }

    /**
     * 返回登录账号名下的应用列表。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页应用资料
     */
    @GetMapping
    @Operation(summary = "分页查询当前账号的应用")
    @ApiResponse(responseCode = "200", description = "应用列表查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "分页参数无效")
    public ApiResult<PageResult<ApplicationResponse>> list(
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size) {
        return ApiResult.success(applicationService.list(SessionContext.requireAccountId(), new PageQuery(page, size)),
                "应用列表查询成功");
    }

    /**
     * 返回指定应用的管理资料及其知识库授权。
     *
     * @param appId 应用标识
     * @return 应用详情
     */
    @GetMapping("/detail")
    @Operation(summary = "查询应用详情")
    @ApiResponse(responseCode = "200", description = "应用详情查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "应用不存在")
    public ApiResult<ApplicationResponse> find(
            @Parameter(description = "应用标识") @RequestParam("appId") UUID appId) {
        return ApiResult.success(applicationService.find(SessionContext.requireAccountId(), appId), "应用详情查询成功");
    }

    /**
     * 创建应用并只在当前响应返回签发的密钥。
     *
     * @param request 应用名称和可选的知识库标识
     * @param response 用于禁止缓存本次密钥响应的 Servlet 响应
     * @return 应用资料和本次签发的密钥
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建应用", description = "应用默认启用，响应包含本次签发的应用密钥。")
    @ApiResponse(responseCode = "201", description = "应用创建成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "应用资料无效")
    @ApiResponse(responseCode = "404", description = "待绑定的知识库不存在")
    public ApiResult<ApplicationCredentialsResponse> create(@RequestBody ApplicationCreateRequest request,
                                                           HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        return ApiResult.success(applicationService.create(SessionContext.requireAccountId(), request), "应用创建成功");
    }

    /**
     * 更新应用的名称、启用状态或知识库授权。
     *
     * @param request 指定应用标识及需要修改的字段
     * @return 更新后的应用资料
     */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改应用", description = "省略的字段保留当前值，空的知识库列表清除已绑定的知识库。")
    @ApiResponse(responseCode = "200", description = "应用修改成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "应用资料无效")
    @ApiResponse(responseCode = "404", description = "应用或待绑定的知识库不存在")
    public ApiResult<ApplicationResponse> update(@RequestBody ApplicationUpdateRequest request) {
        return ApiResult.success(applicationService.update(SessionContext.requireAccountId(), request), "应用修改成功");
    }

    /**
     * 使应用原密钥失效并返回新签发的密钥。
     *
     * @param request 指定需要轮换密钥的应用标识
     * @param response 用于禁止缓存本次密钥响应的 Servlet 响应
     * @return 应用资料和新密钥
     */
    @PostMapping(path = "/rotate-key", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "轮换应用密钥", description = "轮换成功后立即使用新密钥，旧密钥失效。")
    @ApiResponse(responseCode = "200", description = "应用密钥轮换成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "应用标识无效")
    @ApiResponse(responseCode = "404", description = "应用不存在")
    public ApiResult<ApplicationCredentialsResponse> rotateKey(@RequestBody ApplicationKeyRotationRequest request,
                                                              HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        return ApiResult.success(applicationService.rotateKey(SessionContext.requireAccountId(), request.appId()),
                "应用密钥轮换成功");
    }

    /**
     * 删除登录账号名下的指定应用及其知识库授权。
     *
     * @param appId 应用标识
     * @return 数据为空的删除成功响应
     */
    @DeleteMapping
    @Operation(summary = "删除应用")
    @ApiResponse(responseCode = "200", description = "应用删除成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "应用不存在")
    public ApiResult<Void> delete(@Parameter(description = "应用标识") @RequestParam("appId") UUID appId) {
        applicationService.delete(SessionContext.requireAccountId(), appId);
        return ApiResult.success(null, "应用删除成功");
    }
}
