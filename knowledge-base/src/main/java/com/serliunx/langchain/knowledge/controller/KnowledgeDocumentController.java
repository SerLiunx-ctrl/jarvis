package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentLinkRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentReindexRequest;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供当前登录账号的知识库文档管理和索引重建接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@RestController
@RequestMapping(path = "/api/knowledge-bases/documents", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "知识库文档")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)),
        headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "Bearer 认证响应头",
                schema = @Schema(type = "string")))
public class KnowledgeDocumentController {

    private final KnowledgeDocumentService knowledgeDocumentService;

    KnowledgeDocumentController(KnowledgeDocumentService knowledgeDocumentService) {
        this.knowledgeDocumentService = knowledgeDocumentService;
    }

    /**
     * 向当前登录账号拥有的知识库上传文件并安排异步索引。
     *
     * @param knowledgeBaseId 通过表单字段提交的目标知识库标识
     * @param file 通过 {@code file} 表单字段上传的 文字、演示文稿、表格、网页、结构化数据、PDF 或图片文件
     * @param chunkSizeCharacters 文档切片最多包含的字符数，省略时使用所属知识库的设置
     * @param chunkOverlapCharacters 相邻切片预留的重叠字符数，省略时使用所属知识库的设置
     * @return 包含新文档信息的响应
     * @throws KnowledgeApiException 知识库不存在或文件未通过校验时抛出
     * @throws ApiException 文档级切片设置无效时抛出
     * @throws UncheckedIOException 无法读取上传文件时抛出
     */
    @RequirePermission("document:upload")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传知识库文档",
            description = "通过 multipart/form-data 的 knowledgeBaseId 字段指定知识库，"
                    + "通过 file 字段上传 UTF-8 的 TXT、Markdown、CSV、JSON、XML、HTML，或未加密的 Word、Excel、PPT、PPTX、PDF、PNG 和 JPEG 文件。"
                    + "可在同一表单中指定本次文档的切片大小和重叠量。上传成功后返回待索引状态和有效索引设置。"
                    + "PDF 索引提取文本层，切片带页码。Excel 切片带工作表名称和单元格范围。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = MediaType.MULTIPART_FORM_DATA_VALUE, schema = @Schema(implementation = UploadForm.class))))
    @ApiResponse(responseCode = "201", description = "文档上传成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识、切片设置或文件无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "413", description = "文件大小超过上传限制", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "415", description = "不支持的请求媒体类型或文档格式", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "对象存储或登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> upload(
            @Parameter(hidden = true) @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @RequestPart("file") MultipartFile file,
            @Parameter(hidden = true)
            @RequestParam(name = "chunkSizeCharacters", required = false) Integer chunkSizeCharacters,
            @Parameter(hidden = true)
            @RequestParam(name = "chunkOverlapCharacters", required = false) Integer chunkOverlapCharacters) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        try (InputStream content = file.getInputStream()) {
            var document = knowledgeDocumentService.upload(ownerAccountId, knowledgeBaseId, file.getOriginalFilename(),
                    file.getSize(), content, chunkSizeCharacters, chunkOverlapCharacters);
            return ApiResult.success(document, "文档上传成功");
        } catch (IOException exception) {
            throw new UncheckedIOException("读取上传文件失败", exception);
        }
    }

    /**
     * 按名称、格式和索引状态分页查询当前登录账号在指定知识库中的文档。
     *
     * @param knowledgeBaseId 待查询的知识库标识
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @param name 可选的文档名称搜索词
     * @param format 可选的文档格式
     * @param status 可选的索引状态
     * @param sortBy 排序字段，默认 createdAt
     * @param sortOrder 排序方向，默认 desc
     * @return 当前页的文档记录及总条数
     * @throws KnowledgeApiException 未找到当前账号拥有的指定知识库时抛出
     */
    @RequirePermission("document:read")
    @GetMapping
    @Operation(summary = "分页查询知识库文档", description = "支持组合筛选，默认按添加时间降序返回匹配的文档。")
    @ApiResponse(responseCode = "200", description = "知识库文档分页结果", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识、分页或筛选参数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<PageResult<KnowledgeDocumentResponse>> list(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数，最多 100 条")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size,
            @Parameter(description = "按文档名称模糊筛选，忽略大小写")
            @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "文档格式", schema = @Schema(allowableValues = {"TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML"}))
            @RequestParam(name = "format", required = false) String format,
            @Parameter(description = "索引状态", schema = @Schema(allowableValues = {"PENDING", "PROCESSING", "READY", "FAILED"}))
            @RequestParam(name = "status", required = false) String status,
            @Parameter(description = "排序字段", schema = @Schema(allowableValues = {"fileName", "format", "sizeBytes", "chunkCount", "status", "createdAt"}))
            @RequestParam(name = "sortBy", defaultValue = "createdAt") String sortBy,
            @Parameter(description = "排序方向", schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(name = "sortOrder", defaultValue = "desc") String sortOrder) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        return ApiResult.success(knowledgeDocumentService.list(ownerAccountId, knowledgeBaseId, new PageQuery(page, size),
                name, format, status, sortBy, sortOrder), "查询成功");
    }

    /**
     * 查询当前登录账号在指定知识库中的文档信息和状态。
     *
     * @param knowledgeBaseId 所属知识库标识
     * @param documentId 待查询的文档标识
     * @return 包含文档详情的响应
     * @throws KnowledgeApiException 知识库不存在或未找到其中的指定文档时抛出
     */
    @RequirePermission("document:read")
    @GetMapping("/detail")
    @Operation(summary = "查询知识库文档详情",
            description = "通过 indexProgress 查询当前任务的阶段、已向量化切片数、总数和更新时间。"
                    + "状态为 PENDING 或 PROCESSING 时可按需轮询，READY 或 FAILED 时结束轮询。")
    @ApiResponse(responseCode = "200", description = "知识库文档详情", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库或文档标识缺失或格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库或文档不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> find(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam("documentId") UUID documentId) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        return ApiResult.success(knowledgeDocumentService.find(ownerAccountId, knowledgeBaseId, documentId), "查询成功");
    }

    /**
     * 为当前账号的单个知识库文档提交索引重试或重建任务。
     *
     * @param request 待重新索引的知识库和文档标识
     * @return 文档元数据和待索引状态
     * @throws KnowledgeApiException 文档不可访问或已有索引任务时抛出
     */
    @RequirePermission("kb:rebuild")
    @PostMapping(path = "/reindex", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "重试或重建文档索引",
            description = "允许重新索引 READY 或 FAILED 文档，沿用已保存的文档索引设置。"
                    + "任务在后台执行，最近一次成功发布的切片持续可用，直到新切片成功替换。")
    @ApiResponse(responseCode = "202", description = "索引任务已提交，业务码为 200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库或文档标识缺失或格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库或文档不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "文档已有索引任务，业务码为 4005", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> reindex(@RequestBody KnowledgeDocumentReindexRequest request) {
        return ApiResult.success(knowledgeDocumentService.reindex(SessionContext.requireAccountId(),
                request.requireKnowledgeBaseId(), request.requireDocumentId()), "索引任务已提交");
    }

    /**
     * 删除当前登录账号在指定知识库中的文档。
     *
     * @param knowledgeBaseId 所属知识库标识
     * @param documentId 待删除的文档标识
     * @return 业务数据为 {@code null} 的成功响应
     * @throws KnowledgeApiException 知识库不存在或未找到其中的指定文档时抛出
     */
    @RequirePermission("document:delete")
    @DeleteMapping
    @Operation(summary = "移除知识库文档引用", description = "清理当前知识库中的引用和切片，保留账号原文件。")
    @ApiResponse(responseCode = "200", description = "文档删除成功，响应中的 data 为 null", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库或文档标识缺失或格式无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库或文档不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "对象存储客户端或登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Void> delete(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam("documentId") UUID documentId) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        knowledgeDocumentService.delete(ownerAccountId, knowledgeBaseId, documentId);
        return ApiResult.success(null, "文档删除成功");
    }

    /**
     * 将当前账号已保存的文件加入知识库并安排独立索引。
     *
     * @param request 知识库标识、文件标识及可选的切片参数
     * @return 新建的知识库文档信息
     */
    @RequirePermission("document:upload")
    @PostMapping(path = "/link", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "将已有文件加入知识库")
    @ApiResponse(responseCode = "201", description = "文件加入成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "请求参数或切片设置无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库或账号文件不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "该文件已加入此知识库", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeDocumentResponse> link(@RequestBody KnowledgeDocumentLinkRequest request) {
        return ApiResult.success(knowledgeDocumentService.link(SessionContext.requireAccountId(),
                request.knowledgeBaseId(), request.fileId(), request.chunkSizeCharacters(),
                request.chunkOverlapCharacters()), "文件加入知识库成功");
    }

    @Schema(description = "文档上传表单")
    record UploadForm(
            @Schema(description = "目标知识库标识", requiredMode = Schema.RequiredMode.REQUIRED) UUID knowledgeBaseId,
            @Schema(description = "UTF-8 的 TXT、Markdown，或未加密的 DOC、DOCX、XLS、XLSX 和 PDF 文件", type = "string", format = "binary",
                    requiredMode = Schema.RequiredMode.REQUIRED) String file,
            @Schema(description = "每个切片最多包含的 Unicode 码点数，省略时使用知识库设置",
                    minimum = "1") Integer chunkSizeCharacters,
            @Schema(description = "相邻切片的重叠 Unicode 码点数，须小于切片长度，省略时使用知识库设置",
                    minimum = "0") Integer chunkOverlapCharacters) {
    }
}
