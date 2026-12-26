package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileRenameRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileResponse;
import com.serliunx.langchain.knowledge.dto.FileRevision;
import com.serliunx.langchain.knowledge.service.KnowledgeFileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 提供当前登录账号的独立文件管理接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@RestController
@RequestMapping("/api/files")
@Tag(name = "账号文件")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "400", description = "请求内容或参数无效", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "503", description = "登录会话或文件存储服务暂不可用", content = @Content(
        mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
public class KnowledgeFileController {

    private final KnowledgeFileService files;

    KnowledgeFileController(KnowledgeFileService files) {
        this.files = files;
    }

    /**
     * 按指定列排序后分页查询当前登录账号的文件与引用情况。
     *
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @param name 可选的文件名搜索词
     * @param format 可选的文件格式
     * @param referenced 可选的知识库引用状态
     * @param sortBy 排序字段，默认 createdAt
     * @param sortOrder 排序方向，默认 desc
     * @return 当前页文件资料及分页统计
     */
    @RequirePermission("document:read")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询账号文件")
    @ApiResponse(responseCode = "200", description = "文件列表查询成功", useReturnTypeSchema = true)
    public ApiResult<PageResult<KnowledgeFileResponse>> list(
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数，最多 100 条")
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size,
            @Parameter(description = "文件名称包含的文字，忽略大小写")
            @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "可选的文件格式", schema = @Schema(allowableValues = {"TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML"}))
            @RequestParam(name = "format", required = false) String format,
            @Parameter(description = "为 true 时筛选被知识库引用的文件，为 false 时筛选未引用的文件")
            @RequestParam(name = "referenced", required = false) Boolean referenced,
            @Parameter(description = "文件夹完整路径，空字符串表示根目录") @RequestParam(name = "folder", required = false) String folder,
            @Parameter(description = "匹配文件标签") @RequestParam(name = "tag", required = false) String tag,
            @Parameter(description = "按 SHA-256 摘要查找相同文件") @RequestParam(name = "sha256", required = false) String sha256,
            @Parameter(description = "排序字段", schema = @Schema(allowableValues = {"fileName", "format", "sizeBytes", "createdAt"}))
            @RequestParam(name = "sortBy", defaultValue = "createdAt") String sortBy,
            @Parameter(description = "排序方向", schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(name = "sortOrder", defaultValue = "desc") String sortOrder) {
        return ApiResult.success(files.list(SessionContext.requireAccountId(), name, format, referenced, folder, tag, sha256,
                new PageQuery(page, size), sortBy, sortOrder), "文件列表查询成功");
    }

    /**
     * 查询文件资料和引用该文件的各知识库。
     *
     * @param fileId 文件标识
     * @return 当前账号的文件详情
     */
    @RequirePermission("document:read")
    @GetMapping(path = "/detail", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询账号文件详情")
    @ApiResponse(responseCode = "200", description = "文件详情查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "文件不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeFileResponse> find(
            @Parameter(description = "文件标识") @RequestParam("fileId") UUID fileId) {
        return ApiResult.success(files.find(SessionContext.requireAccountId(), fileId), "文件详情查询成功");
    }

    /**
     * 上传可在多个知识库中复用的文件。
     *
     * @param file 待上传的 文字、演示文稿、表格、网页、结构化数据、PDF 或图片文件
     * @return 新建的账号文件资料
     * @throws UncheckedIOException 无法读取上传内容时抛出
     */
    @RequirePermission("document:upload")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传账号文件", description = "支持 TXT、Markdown、Word、Excel、PPT、PPTX、CSV、JSON、XML、HTML、PDF、PNG 和 JPEG，上传后可加入一个或多个知识库。")
    @ApiResponse(responseCode = "201", description = "文件上传成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "413", description = "文件大小超过限制", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "415", description = "文件格式不受支持", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeFileResponse> upload(@RequestPart("file") MultipartFile file) {
        UUID accountId = SessionContext.requireAccountId();
        try (var content = file.getInputStream()) {
            return ApiResult.success(files.upload(accountId, file.getOriginalFilename(), file.getSize(), content),
                    "文件上传成功");
        } catch (IOException exception) {
            throw new UncheckedIOException("读取上传文件失败", exception);
        }
    }

    /**
     * 更改账号文件及其知识库引用中的显示名称。
     *
     * @param request 文件标识与新的文件名
     * @return 更新后的文件资料
     */
    @RequirePermission("document:update")
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "重命名账号文件")
    @ApiResponse(responseCode = "200", description = "文件重命名成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "文件不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeFileResponse> rename(@RequestBody KnowledgeFileRenameRequest request) {
        return ApiResult.success(files.rename(SessionContext.requireAccountId(), request.fileId(), request.fileName()),
                "文件重命名成功");
    }

    /**
     * 通过附件响应发送文件的原始内容。
     *
     * @param fileId 文件标识
     * @param response 下载使用的 Servlet 响应
     * @throws IOException 向客户端发送内容失败时抛出
     */
    @RequirePermission("document:download")
    @GetMapping("/download")
    @Operation(summary = "下载账号文件")
    @ApiResponse(responseCode = "200", description = "文件原始内容", content = @Content(
            mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "404", description = "文件不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public void download(@Parameter(description = "文件标识") @RequestParam("fileId") UUID fileId,
                         HttpServletResponse response) throws IOException {
        var download = files.openDownload(SessionContext.requireAccountId(), fileId);
        try (var content = download.content()) {
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(download.fileName(), UTF_8).build().toString());
            response.setContentLengthLong(download.sizeBytes());
            content.transferTo(response.getOutputStream());
        }
    }

    /**
     * 删除当前账号尚未被知识库引用的文件。
     *
     * @param fileId 文件标识
     * @return 数据为空的删除成功响应
     */
    @RequirePermission("document:delete")
    @DeleteMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "删除未被引用的账号文件")
    @ApiResponse(responseCode = "200", description = "文件删除成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "文件不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "仍有知识库引用该文件", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Void> delete(@Parameter(description = "文件标识") @RequestParam("fileId") UUID fileId) {
        files.delete(SessionContext.requireAccountId(), fileId);
        return ApiResult.success(null, "文件删除成功");
    }

    /** 原子删除当前账号未引用的原文件及其历史版本。 */
    @RequirePermission("document:delete")
    @DeleteMapping("/batch")
    @Operation(summary = "批量删除未引用文件", description = "全部成功或全部回滚，仍有引用时返回 409 和业务码 6002")
    public ApiResult<Void> deleteBatch(@Parameter(description = "1 至 100 个文件标识，使用逗号分隔或重复传参")
                                       @RequestParam("fileIds") java.util.List<UUID> fileIds) {
        files.deleteBatch(SessionContext.requireAccountId(), fileIds);
        return ApiResult.success(null, "文件已删除");
    }

    /** 编辑账号文件标签与逻辑目录。 */
    @RequirePermission("document:update")
    @PutMapping("/organize")
    @Operation(summary = "设置文件夹与标签")
    public ApiResult<KnowledgeFileResponse> organize(@RequestBody FileRevision.Organize request) {
        return ApiResult.success(files.organize(SessionContext.requireAccountId(), request), "文件归类已更新");
    }

    /** 替换同格式内容并生成新版本，保留旧内容用于回滚。 */
    @RequirePermission({"document:update", "document:upload"})
    @PostMapping(path = "/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "替换文件并重新索引所有引用", description = "内容相同不新增版本，有人工切片时拒绝覆盖")
    public ApiResult<KnowledgeFileResponse> replace(@Parameter(description = "文件标识") @RequestParam("fileId") UUID fileId,
                                                    @RequestPart("file") MultipartFile file) throws java.io.IOException {
        try (var content = file.getInputStream()) {
            return ApiResult.success(files.replace(SessionContext.requireAccountId(), fileId, file.getOriginalFilename(),
                    file.getSize(), content), "文件版本已更新");
        }
    }

    /** 分页列出当前文件可恢复的历史版本。 */
    @RequirePermission("document:read")
    @GetMapping("/versions")
    @Operation(summary = "分页查询历史版本")
    public ApiResult<PageResult<FileRevision>> versions(@Parameter(description = "文件标识") @RequestParam("fileId") UUID fileId,
            @Parameter(description = "页码") @RequestParam(name="page", defaultValue="1") int page,
            @Parameter(description = "每页条数") @RequestParam(name="size", defaultValue="20") int size) {
        return ApiResult.success(files.versions(SessionContext.requireAccountId(), fileId, new PageQuery(page,size)), "查询成功");
    }

    /** 将指定历史内容还原为一个新版本。 */
    @RequirePermission("document:update")
    @PostMapping("/restore")
    @Operation(summary = "恢复历史文件并重新索引所有引用")
    public ApiResult<KnowledgeFileResponse> restore(@RequestBody FileRevision.Restore request) {
        return ApiResult.success(files.restore(SessionContext.requireAccountId(), request), "已恢复历史版本");
    }
}
