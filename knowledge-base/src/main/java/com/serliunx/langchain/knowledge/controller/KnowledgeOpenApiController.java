package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentReindexRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.dto.PublicKnowledgeBaseCreateRequest;
import com.serliunx.langchain.knowledge.dto.PublicKnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.PublicKnowledgeBaseUpdateRequest;
import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import com.serliunx.langchain.knowledge.service.KnowledgeOpenApiService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

/**
 * 为已认证应用提供授权知识库、文档、切片和检索接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@RestController
@Tag(name = "开放知识库")
@RequestMapping(path = "/api/open/v1/knowledge-bases", produces = MediaType.APPLICATION_JSON_VALUE)
@ApiResponse(responseCode = "400", description = "请求参数或内容无效", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "401", description = "应用凭据无效或应用已停用", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "503", description = "认证、向量模型或对象存储服务暂不可用", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
public class KnowledgeOpenApiController {

    private final ApplicationService applications;
    private final KnowledgeOpenApiService knowledge;

    KnowledgeOpenApiController(ApplicationService applications, KnowledgeOpenApiService knowledge) {
        this.applications = applications;
        this.knowledge = knowledge;
    }

    /**
     * 分页列出当前应用已获得授权且已开启对外访问的知识库。
     *
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @return 当前页的知识库标识、名称及分页信息
     * @throws ApiException 应用凭据或分页参数无效时抛出
     */
    @GetMapping
    @Operation(summary = "查询应用可访问的知识库")
    @ApiResponse(responseCode = "200", description = "当前应用可访问的知识库分页", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "分页参数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<PageResult<PublicKnowledgeBaseResponse>> list(
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数，最多 100 条")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size) {
        return ApiResult.success(applications.listAccessibleKnowledgeBases(requireApplication(), new PageQuery(page, size)),
                "查询成功");
    }

    /**
     * 创建归属应用所属账号的知识库，并为当前应用添加访问授权。
     *
     * @param request 知识库名称和可选的索引设置
     * @return 新建知识库的详情
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建知识库", description = "创建的知识库默认开放，仅自动授权给当前应用。")
    @ApiResponse(responseCode = "201", description = "知识库创建成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "名称、索引设置或请求格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeBaseResponse> create(@RequestBody PublicKnowledgeBaseCreateRequest request) {
        return ApiResult.success(knowledge.create(requireApplication(), request.settings()), "知识库创建成功");
    }

    /**
     * 获取应用已获授权的知识库详情及有效索引设置。
     *
     * @param knowledgeBaseId 目标知识库标识
     * @return 知识库详情
     */
    @GetMapping("/detail")
    @Operation(summary = "查询授权知识库详情")
    @ApiResponse(responseCode = "200", description = "知识库详情查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeBaseResponse> find(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId) {
        return ApiResult.success(knowledge.find(requireApplication(), knowledgeBaseId), "知识库详情查询成功");
    }

    /**
     * 修改授权知识库的名称和索引设置。
     *
     * @param request 知识库标识以及需要修改的字段
     * @return 更新后的知识库详情
     */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改授权知识库", description = "可修改名称和索引设置，知识库对外开放状态由平台账号管理。")
    @ApiResponse(responseCode = "200", description = "知识库修改成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识、索引设置或请求格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeBaseResponse> update(@RequestBody PublicKnowledgeBaseUpdateRequest request) {
        return ApiResult.success(knowledge.update(requireApplication(), request.requireKnowledgeBaseId(), request.settings()),
                "知识库修改成功");
    }

    /**
     * 删除已授权且已对外开放的知识库及其中的文档引用，保留账号原文件。
     *
     * @param knowledgeBaseId 目标知识库标识
     * @return 数据为空的删除成功响应
     */
    @DeleteMapping
    @Operation(summary = "删除授权知识库", description = "同时删除库内文档引用、切片和应用授权，保留账号原文件。")
    @ApiResponse(responseCode = "200", description = "知识库删除成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Void> delete(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId) {
        knowledge.delete(requireApplication(), knowledgeBaseId);
        return ApiResult.success(null, "知识库删除成功");
    }

    /**
     * 将文档上传到授权知识库并安排异步索引。
     *
     * @param knowledgeBaseId 表单中的目标知识库标识
     * @param file 待上传的文档
     * @param chunkSizeCharacters 可选的文档级切片长度
     * @param chunkOverlapCharacters 可选的文档级切片重叠长度
     * @return 文档详情和初始索引状态
     * @throws UncheckedIOException 无法读取上传内容时抛出
     */
    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传文档到授权知识库",
            description = "支持 UTF-8 的 TXT、Markdown，未加密的 DOC、DOCX、XLS、XLSX 和带文本层的 PDF，可指定单个文档的切片参数。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                    schema = @Schema(implementation = KnowledgeDocumentController.UploadForm.class))))
    @ApiResponse(responseCode = "201", description = "文档上传成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "文档、知识库标识或切片设置无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "413", description = "文件大小超过上传限制", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "415", description = "不支持的请求媒体类型或文档格式", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> upload(
            @Parameter(hidden = true) @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @RequestPart("file") MultipartFile file,
            @Parameter(hidden = true)
            @RequestParam(name = "chunkSizeCharacters", required = false) Integer chunkSizeCharacters,
            @Parameter(hidden = true)
            @RequestParam(name = "chunkOverlapCharacters", required = false) Integer chunkOverlapCharacters) {
        var application = requireApplication();
        try (var content = file.getInputStream()) {
            return ApiResult.success(knowledge.upload(application, knowledgeBaseId, file.getOriginalFilename(),
                    file.getSize(), content, chunkSizeCharacters, chunkOverlapCharacters), "文档上传成功");
        } catch (IOException exception) {
            throw new UncheckedIOException("读取上传文件失败", exception);
        }
    }

    /**
     * 分页查询已授权知识库中的文档和索引状态。
     *
     * @param knowledgeBaseId 文档所属知识库标识
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @return 文档资料及分页信息
     */
    @GetMapping("/documents")
    @Operation(summary = "查询授权知识库的文档")
    @ApiResponse(responseCode = "200", description = "文档列表查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<PageResult<KnowledgeDocumentResponse>> listDocuments(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数，最多 100 条")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size) {
        return ApiResult.success(knowledge.listDocuments(requireApplication(), knowledgeBaseId, new PageQuery(page, size)),
                "文档列表查询成功");
    }

    /**
     * 查询授权知识库中的一份文档资料。
     *
     * @param knowledgeBaseId 文档所属知识库标识
     * @param documentId 目标文档标识
     * @return 文档详情及索引状态
     */
    @GetMapping("/documents/detail")
    @Operation(summary = "查询授权知识库的文档详情",
            description = "通过 indexProgress 查询当前任务的阶段、已向量化切片数、总数和更新时间。"
                    + "状态为 PENDING 或 PROCESSING 时可按需轮询，READY 或 FAILED 时结束轮询。")
    @ApiResponse(responseCode = "200", description = "文档详情查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库或文档不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> findDocument(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam("documentId") UUID documentId) {
        return ApiResult.success(knowledge.findDocument(requireApplication(), knowledgeBaseId, documentId),
                "文档详情查询成功");
    }

    /**
     * 为应用授权知识库中的单个文档提交索引重试或重建任务。
     *
     * @param request 待重新索引的知识库和文档标识
     * @return 文档元数据和待索引状态
     */
    @PostMapping(path = "/documents/reindex", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "重试或重建授权文档索引",
            description = "允许重新索引 READY 或 FAILED 文档，沿用已保存的文档索引设置。"
                    + "任务在后台执行，最近一次成功发布的切片持续可用，直到新切片成功替换。")
    @ApiResponse(responseCode = "202", description = "索引任务已提交，业务码为 200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库或文档不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "文档已有索引任务，业务码为 4005", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> reindexDocument(@RequestBody KnowledgeDocumentReindexRequest request) {
        return ApiResult.success(knowledge.reindexDocument(requireApplication(), request.requireKnowledgeBaseId(),
                request.requireDocumentId()), "索引任务已提交");
    }

    /**
     * 移除授权知识库中的指定文档引用及其切片，保留账号原文件。
     *
     * @param knowledgeBaseId 文档所属知识库标识
     * @param documentId 目标文档标识
     * @return 数据为空的删除成功响应
     */
    @DeleteMapping("/documents")
    @Operation(summary = "移除授权知识库中的文档引用", description = "清理当前知识库中的引用和切片，保留账号原文件。")
    @ApiResponse(responseCode = "200", description = "文档删除成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库或文档不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Void> deleteDocument(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam("documentId") UUID documentId) {
        knowledge.deleteDocument(requireApplication(), knowledgeBaseId, documentId);
        return ApiResult.success(null, "文档删除成功");
    }

    /**
     * 分页读取授权知识库内已发布的文档切片。
     *
     * @param knowledgeBaseId 文档所属知识库标识
     * @param documentId 目标文档标识
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @return 切片正文、标题路径及分页信息
     */
    @GetMapping("/documents/chunks")
    @Operation(summary = "查询已授权文档的切片", description = "查询最近一次成功发布的切片。从未发布时返回空页。")
    @ApiResponse(responseCode = "200", description = "文档切片查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "知识库或文档不可访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<PageResult<KnowledgeDocumentChunkResponse>> listChunks(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam("documentId") UUID documentId,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数，最多 100 条")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size) {
        return ApiResult.success(knowledge.listChunks(requireApplication(), knowledgeBaseId, documentId,
                new PageQuery(page, size)), "文档切片查询成功");
    }

    /**
     * 核对应用的当前授权与知识库开关，再使用知识库的混合检索返回文档切片。
     *
     * @param request 包含知识库标识、问题和可选返回条数
     * @return 检索命中的切片、余弦相似度和来源
     * @throws ApiException 知识库不可访问、入参无效或检索服务不可用时抛出
     */
    @PostMapping(path = "/search", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "检索已授权知识库",
            description = "为 knowledgeBaseIds 中的全部知识库校验应用授权，合并排序后返回全局 TopK。兼容原有 knowledgeBaseId 请求。"
                    + "缓存启用时，相同知识库版本、问题和 topK 在有效期内复用结果。")
    @ApiResponse(responseCode = "200", description = "检索成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识、问题或返回条数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在、未授权或已关闭对应用访问", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "当前模型与既有索引不匹配", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeSearchResponse> search(@RequestBody KnowledgeSearchRequest request) {
        return ApiResult.success(knowledge.search(requireApplication(), request), "检索成功");
    }

    private static ApplicationPrincipal requireApplication() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof ApplicationPrincipal application) {
            return application;
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, ApplicationApiCode.INVALID_CREDENTIALS, "应用凭据无效");
    }
}
