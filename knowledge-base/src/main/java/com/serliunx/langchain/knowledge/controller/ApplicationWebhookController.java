package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.ApplicationWebhook;
import com.serliunx.langchain.knowledge.service.ApplicationWebhookService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 为平台账号提供应用事件回调的订阅管理。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequirePermission({"application:manage", "open:webhook"})
@Tag(name = "应用管理")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping(path = "/api/applications/webhook", produces = MediaType.APPLICATION_JSON_VALUE)
public class ApplicationWebhookController {

    private final ApplicationWebhookService webhooks;

    ApplicationWebhookController(ApplicationWebhookService webhooks) {
        this.webhooks = webhooks;
    }

    /** 返回指定应用的订阅与投递状态，不含签名密钥。 */
    @GetMapping
    @Operation(summary = "查询应用事件订阅")
    public ApiResult<ApplicationWebhook.Settings> settings(
            @Parameter(description = "应用标识") @RequestParam("appId") UUID appId) {
        return ApiResult.success(webhooks.settings(SessionContext.requireAccountId(), appId), "查询成功");
    }

    /** 保存订阅并返回一次性的签名密钥，禁止缓存。 */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "替换应用事件订阅", description = "清除旧订阅的待投递记录并重新签发密钥，仅发送有文档查看权限的库事件。")
    public ApiResult<ApplicationWebhook.Created> subscribe(@RequestBody ApplicationWebhook.Request request,
                                                           HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ApiResult.success(webhooks.subscribe(SessionContext.requireAccountId(), request), "订阅成功");
    }

    /** 删除订阅并停止后续投递。 */
    @DeleteMapping
    @Operation(summary = "取消应用事件订阅")
    public ApiResult<Void> unsubscribe(@Parameter(description = "应用标识") @RequestParam("appId") UUID appId) {
        webhooks.unsubscribe(SessionContext.requireAccountId(), appId);
        return ApiResult.success(null, "已取消订阅");
    }
}
