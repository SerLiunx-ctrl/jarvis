package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseCreateRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseFilterOptionsResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseSummaryResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseUpdateRequest;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供当前登录账号的知识库创建、查询、设置更新和删除接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@RestController
@RequestMapping(path = "/api/knowledge-bases", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "知识库管理")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)),
        headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "Bearer 认证响应头",
                schema = @Schema(type = "string")))
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final AccessPolicyService access;

    KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService, AccessPolicyService access) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.access = access;
    }

    /**
     * 为当前登录账号创建知识库并以 HTTP 201 返回创建结果。
     *
     * @param request 包含知识库名称和可选索引设置的创建请求
     * @return 包含新知识库信息和索引设置的响应
     * @throws ApiException 当前账号不存在或名称、索引设置不符合要求时抛出
     */
    @RequirePermission("kb:create")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建知识库", description = "名称必填。可通过 fileIds 同时引用已上传的文件，未指定的索引设置使用系统默认值。")
    @ApiResponse(responseCode = "201", description = "知识库创建成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "请求体格式无效或名称、索引设置不符合要求", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "当前账号或所引用的文件不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeBaseResponse> create(@RequestBody KnowledgeBaseCreateRequest request) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        if (request.fileIds() != null && !request.fileIds().isEmpty()) {
            access.require(ownerAccountId, "document:upload");
        }
        if (request.processing()!=null) {
            access.require(ownerAccountId,"kb:processing");
            if ("REVIEW".equals(request.processing().sensitiveMode())) access.require(ownerAccountId,"kb:review");
        }
        return ApiResult.success(knowledgeBaseService.create(ownerAccountId, request.settings(), request.fileIds(),
                request.processing()), "知识库创建成功");
    }

    /**
     * 按名称、模型和应用绑定条件分页查询当前登录账号的知识库。
     *
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @param name 可选的名称搜索词
     * @param embeddingModel 可选的当前向量模型名称
     * @param appId 可选的绑定应用标识
     * @param bound 可选的应用绑定状态
     * @return 当前页的知识库记录及总条数
     */
    @RequirePermission("kb:list")
    @GetMapping
    @Operation(summary = "分页查询当前账号的知识库", description = "筛选条件可以组合，结果按最近修改时间降序排列。")
    @ApiResponse(responseCode = "200", description = "知识库分页结果", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "分页或筛选参数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<PageResult<KnowledgeBaseSummaryResponse>> list(
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数，最多 100 条")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size,
            @Parameter(description = "按知识库名称模糊筛选，忽略大小写")
            @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "按当前使用的向量模型名称精确筛选")
            @RequestParam(name = "embeddingModel", required = false) String embeddingModel,
            @Parameter(description = "只查询与指定应用绑定的知识库")
            @RequestParam(name = "appId", required = false) UUID appId,
            @Parameter(description = "是否已绑定任意应用。值为 false 时查询未绑定的知识库，并且不能与 appId 同传")
            @RequestParam(name = "bound", required = false) Boolean bound) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        return ApiResult.success(knowledgeBaseService.list(ownerAccountId, new PageQuery(page, size), name,
                embeddingModel, appId, bound), "查询成功");
    }

    /**
     * 查询当前登录账号的模型和绑定应用筛选选项。
     *
     * @return 平台知识库列表使用的筛选选项
     */
    @RequirePermission("kb:list")
    @GetMapping("/filter-options")
    @Operation(summary = "查询知识库筛选选项")
    @ApiResponse(responseCode = "200", description = "当前账号的模型及应用筛选选项", useReturnTypeSchema = true)
    public ApiResult<KnowledgeBaseFilterOptionsResponse> filterOptions() {
        return ApiResult.success(knowledgeBaseService.filterOptions(SessionContext.requireAccountId()), "查询成功");
    }

    /**
     * 查询当前登录账号拥有的指定知识库。
     *
     * @param knowledgeBaseId 待查询的知识库标识
     * @return 包含知识库详情的响应
     * @throws KnowledgeApiException 未找到当前账号拥有的指定知识库时抛出
     */
    @RequirePermission("kb:list")
    @GetMapping("/detail")
    @Operation(summary = "查询知识库详情")
    @ApiResponse(responseCode = "200", description = "知识库详情", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识缺失或格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeBaseResponse> find(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        return ApiResult.success(knowledgeBaseService.find(ownerAccountId, knowledgeBaseId), "查询成功");
    }

    /**
     * 修改当前登录账号拥有的指定知识库的名称或索引设置。
     *
     * @param request 包含知识库标识及待修改名称或索引设置的请求
     * @return 包含更新后知识库信息的响应
     * @throws ApiException 名称、索引设置不符合要求或未找到当前账号拥有的指定知识库时抛出
     */
    @RequirePermission("kb:update")
    @PutMapping
    @Operation(summary = "修改知识库", description = "在请求体中指定知识库标识。可更新名称、索引设置和对已授权应用的开放状态。省略字段保留当前值。")
    @ApiResponse(responseCode = "200", description = "知识库修改成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识、请求体格式、名称或索引设置无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeBaseResponse> update(@RequestBody KnowledgeBaseUpdateRequest request) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        var settings = request.settings();
        String message = settings.name() == null ? "知识库修改成功" : "知识库名称修改成功";
        return ApiResult.success(knowledgeBaseService.update(ownerAccountId, request.requireKnowledgeBaseId(), settings,
                        request.enabled()),
                message);
    }

    /**
     * 删除当前登录账号的知识库和文档引用，保留账号原文件。
     *
     * @param knowledgeBaseId 待删除的知识库标识
     * @return 业务数据为 {@code null} 的成功响应
     * @throws KnowledgeApiException 未找到当前账号拥有的指定知识库时抛出
     */
    @RequirePermission("kb:delete")
    @DeleteMapping
    @Operation(summary = "删除知识库", description = "删除知识库、库内文档引用和切片，保留账号原文件。")
    @ApiResponse(responseCode = "200", description = "知识库删除成功，响应中的 data 为 null", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识缺失或格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Void> delete(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        knowledgeBaseService.delete(ownerAccountId, knowledgeBaseId);
        return ApiResult.success(null, "知识库删除成功");
    }
}
