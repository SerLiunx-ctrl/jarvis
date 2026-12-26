package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.AccountAppearanceRequest;
import com.serliunx.langchain.knowledge.dto.AccountAppearanceResponse;
import com.serliunx.langchain.knowledge.service.AccountAppearanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供当前登录账号的主题模式、强调色及昼夜主题设置接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@RestController
@RequestMapping(path = "/api/account/settings/appearance", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "账号设置")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "404", description = "账号不存在", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "503", description = "登录会话服务暂不可用", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
public class AccountAppearanceController {

    private final AccountAppearanceService appearances;

    AccountAppearanceController(AccountAppearanceService appearances) {
        this.appearances = appearances;
    }

    /**
     * 查询当前登录账号的外观偏好。
     *
     * @return 外观偏好，从未保存时四个字段均为空
     */
    @GetMapping
    @Operation(summary = "查询当前账号的外观偏好", description = "从未保存时，四个字段均返回空值。")
    @ApiResponse(responseCode = "200", description = "外观偏好查询成功", useReturnTypeSchema = true)
    public ApiResult<AccountAppearanceResponse> find() {
        return ApiResult.success(appearances.find(SessionContext.requireAccountId()), "外观偏好查询成功");
    }

    /**
     * 同时保存当前登录账号的主题模式、强调色、浅色主题和深色主题。
     *
     * @param request 当前账号需要保存的完整外观偏好
     * @return 本次保存的外观偏好
     */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "保存当前账号的外观偏好", description = "主题模式、强调色、浅色主题和深色主题均为必填字段。")
    @ApiResponse(responseCode = "200", description = "外观偏好保存成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "外观偏好字段缺失或取值无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<AccountAppearanceResponse> update(@RequestBody AccountAppearanceRequest request) {
        return ApiResult.success(appearances.update(SessionContext.requireAccountId(), request), "外观偏好保存成功");
    }
}
