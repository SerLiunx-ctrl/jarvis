package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationControls.*;
import com.serliunx.langchain.knowledge.service.ApplicationControlService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 提供平台应用的访问限制、附加密钥、调用链和事件管理接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="应用管理")
@SecurityRequirement(name="bearerAuth")
@RestController
@RequestMapping("/api/applications")
@RequiredArgsConstructor
public class ApplicationControlController {
    private final ApplicationControlService service;

    /** 查询应用的来源网段、文档白名单和检索默认值。 */
    @RequirePermission("application:manage")
    @GetMapping("/controls")
    @Operation(summary="查询应用访问策略")
    public ApiResult<Settings> settings(@Parameter(description="应用标识") @RequestParam("appId") UUID app) {
        return ApiResult.success(service.settings(SessionContext.requireAccountId(),app),"查询成功");
    }

    /** 整体替换应用来源网段、文档白名单与检索默认值。 */
    @RequirePermission("application:manage")
    @PutMapping("/controls")
    @Operation(summary="保存应用访问策略",description="文档白名单仅可缩小已授予的逐库权限。未列入的库不限制文档。")
    public ApiResult<Settings> save(@RequestBody Settings input) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(),input),"已更新应用访问策略");
    }

    /** 获取本应用附加密钥的用途和有效期。 */
    @RequirePermission("application:manage")
    @GetMapping("/keys")
    @Operation(summary="分页查看附加密钥")
    public ApiResult<PageResult<Key>> keys(@Parameter(description="应用标识") @RequestParam("appId") UUID app,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.keys(SessionContext.requireAccountId(),app,new PageQuery(page,size)),"查询成功");
    }

    /** 签发新附加密钥，响应包含一次性明文。 */
    @RequirePermission("application:manage")
    @PostMapping("/keys")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary="创建附加密钥",description="保留主密钥和已有附加密钥，最多 10 个附加密钥。")
    public ApiResult<Issued> issue(@RequestBody Issue input,HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        return ApiResult.success(service.issue(SessionContext.requireAccountId(),input),"请立即保存密钥");
    }

    /** 撤销一个附加密钥。 */
    @RequirePermission("application:manage")
    @DeleteMapping("/keys")
    @Operation(summary="撤销附加密钥")
    public ApiResult<Void> revoke(@Parameter(description="应用标识") @RequestParam("appId") UUID app,
            @Parameter(description="密钥标识") @RequestParam("keyId") UUID key) {
        service.revoke(SessionContext.requireAccountId(),app,key);
        return ApiResult.success(null,"附加密钥已撤销");
    }

    /** 查看调用耗时分解。 */
    @RequirePermission("application:manage")
    @GetMapping("/trace")
    @Operation(summary="按响应头或检索请求标识查询调用链")
    public ApiResult<Trace> trace(@Parameter(description="应用标识") @RequestParam("appId") UUID app,
            @Parameter(description="请求标识") @RequestParam("requestId") UUID request) {
        return ApiResult.success(service.trace(SessionContext.requireAccountId(),app,request),"查询成功");
    }

    /** 分页查看回调投递状态。 */
    @RequirePermission({"application:manage","open:webhook"})
    @GetMapping("/webhook/deliveries")
    @Operation(summary="分页查看回调投递")
    public ApiResult<PageResult<Delivery>> deliveries(@Parameter(description="应用标识") @RequestParam("appId") UUID app,
            @Parameter(description="是否成功") @RequestParam(name="delivered",required=false) Boolean delivered,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.deliveries(SessionContext.requireAccountId(),app,delivered,new PageQuery(page,size)),"查询成功");
    }

    /** 将曾经失败的事件重新加入本应用回调队列。 */
    @RequirePermission({"application:manage","open:webhook"})
    @PostMapping("/webhook/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary="重新投递失败事件")
    public ApiResult<Void> retry(@RequestBody Retry input) {
        service.retry(SessionContext.requireAccountId(),input);
        return ApiResult.success(null,"已重新排队");
    }
}
