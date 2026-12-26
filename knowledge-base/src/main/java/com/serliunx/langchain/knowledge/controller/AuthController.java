package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.framework.security.session.SessionStoreUnavailableException;
import com.serliunx.langchain.knowledge.dto.AccountResponse;
import com.serliunx.langchain.knowledge.service.AuthService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供账号注册、登录、退出登录和查询当前账号的接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@RestController
@RequestMapping(path = "/api/auth", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "账号认证")
public class AuthController {

    private final AuthService authService;

    AuthController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * 接收注册凭据并以 HTTP 201 返回创建的账号信息。
     *
     * @param credentials 注册所用的用户名和密码
     * @return 包含账号标识、用户名和创建时间的响应
     * @throws KnowledgeApiException 注册参数无效或用户名已被使用时抛出
     */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "注册账号")
    @ApiResponse(responseCode = "201", description = "账号创建成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "注册参数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "用户名已被使用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<AccountResponse> register(@RequestBody Credentials credentials) {
        AccountResponse account = authService.register(credentials.username(), credentials.password());
        return ApiResult.success(account, "账号创建成功");
    }

    /**
     * 校验登录凭据，创建会话并返回访问令牌，禁止缓存令牌响应。
     *
     * @param credentials 登录所用的用户名和密码
     * @param response 用于设置缓存控制头的 HTTP 响应
     * @return 包含访问令牌、令牌类型和有效期的响应
     * @throws KnowledgeApiException 凭据缺失或无效时抛出
     * @throws SessionStoreUnavailableException 会话存储不可用时抛出
     */
    @PostMapping("/login")
    @Operation(summary = "登录并获取访问令牌")
    @ApiResponse(responseCode = "200", description = "登录成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "请求体格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "401", description = "用户名或密码不正确", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "403", description = "账号已停用，业务码 2006", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<TokenResponse> login(@RequestBody(required = false) Credentials credentials,
                                          HttpServletResponse response) {
        Credentials request = credentials == null ? new Credentials(null, null) : credentials;
        var token = authService.login(request.username(), request.password());
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        return ApiResult.success(new TokenResponse(token.accessToken(), token.tokenType(), token.expiresIn()), "登录成功");
    }

    /**
     * 撤销请求所携带的访问令牌对应的登录会话。
     *
     * @return 业务数据为 {@code null} 的成功响应
     * @throws SessionStoreUnavailableException 会话存储不可用时抛出
     */
    @PostMapping("/logout")
    @Operation(summary = "退出登录", description = "撤销当前 Bearer 访问令牌对应的会话。",
            security = @SecurityRequirement(name = BEARER_AUTH))
    @ApiResponse(responseCode = "200", description = "退出登录成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)),
            headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "Bearer 认证响应头",
                    schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "503", description = "登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Void> logout() {
        authService.logout(SessionContext.requireAccessToken());
        return ApiResult.success(null, "退出登录成功");
    }

    /**
     * 根据认证会话中的账号标识查询当前登录账号。
     *
     * @return 包含当前账号信息的响应
     * @throws KnowledgeApiException 当前账号不存在时抛出
     */
    @GetMapping("/me")
    @Operation(summary = "查询当前登录账号", security = @SecurityRequirement(name = BEARER_AUTH))
    @ApiResponse(responseCode = "200", description = "当前账号信息", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)),
            headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "Bearer 认证响应头",
                    schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "403", description = "账号已停用，业务码 2006", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "账号不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<AccountResponse> me() {
        return ApiResult.success(authService.findAccount(SessionContext.requireAccountId()), "查询成功");
    }

    @Schema(description = "注册或登录凭据")
    public record Credentials(
            @Schema(description = "用户名由 3 至 32 个英文字母、数字或下划线组成，区分大小写",
                    pattern = AuthService.USERNAME_PATTERN, requiredMode = Schema.RequiredMode.REQUIRED) String username,
            @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY, requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "密码最多占用 72 个 UTF-8 字节，注册时须至少包含 8 个字符") String password) {

        /**
         * 返回隐藏用户名和密码的字符串表示。
         *
         * @return 脱敏后的凭据摘要
         */
        @Override
        public String toString() {
            return "Credentials[已隐藏]";
        }
    }

    @Schema(description = "登录成功后签发的访问令牌")
    public record TokenResponse(
            @Schema(description = "通过 Authorization 请求头携带的会话访问令牌") String accessToken,
            @Schema(description = "令牌类型", example = "Bearer") String tokenType,
            @Schema(description = "令牌有效期，单位为秒") long expiresIn) {

        /**
         * 返回隐藏访问令牌及其响应字段的字符串表示。
         *
         * @return 脱敏后的令牌响应摘要
         */
        @Override
        public String toString() {
            return "TokenResponse[已隐藏]";
        }
    }
}
