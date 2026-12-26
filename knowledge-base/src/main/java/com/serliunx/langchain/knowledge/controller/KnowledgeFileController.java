package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileRenameRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileResponse;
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
     * 分页查询当前登录账号的文件与引用情况。
     *
     * @param page 从 1 开始的页码
     * @param size 每页条数
     * @param name 可选的文件名搜索词
     * @param format 可选的文件格式
     * @param referenced 可选的知识库引用状态
     * @return 当前页文件资料及分页统计
     */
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
            @Parameter(description = "可选的文件格式", schema = @Schema(allowableValues = {"TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF"}))
            @RequestParam(name = "format", required = false) String format,
            @Parameter(description = "为 true 时筛选被知识库引用的文件，为 false 时筛选未引用的文件")
            @RequestParam(name = "referenced", required = false) Boolean referenced) {
        return ApiResult.success(files.list(SessionContext.requireAccountId(), name, format, referenced,
                new PageQuery(page, size)), "文件列表查询成功");
    }

    /**
     * 查询文件资料和引用该文件的各知识库。
     *
     * @param fileId 文件标识
     * @return 当前账号的文件详情
     */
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
     * @param file 待上传的 TXT、Markdown、DOC、DOCX、XLS、XLSX 或 PDF 文件
     * @return 新建的账号文件资料
     * @throws UncheckedIOException 无法读取上传内容时抛出
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传账号文件", description = "支持 TXT、Markdown、Word、Excel 和 PDF，上传后可加入一个或多个知识库。")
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
}
