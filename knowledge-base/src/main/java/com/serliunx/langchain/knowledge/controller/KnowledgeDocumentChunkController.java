package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentChunkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供当前登录账号的知识库文档切片分页查询接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@RestController
@RequirePermission("chunk:read")
@RequestMapping(path = "/api/knowledge-bases/documents/chunks",
        produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "知识库文档")
@SecurityRequirement(name = BEARER_AUTH)
public class KnowledgeDocumentChunkController {

    private final KnowledgeDocumentChunkService chunkService;

    KnowledgeDocumentChunkController(KnowledgeDocumentChunkService chunkService) {
        this.chunkService = chunkService;
    }

    /**
     * 按原文顺序分页查询当前账号所属文档的切片。
     *
     * @param knowledgeBaseId 所属知识库标识
     * @param documentId 待查询的文档标识
     * @param page 页码，从 1 开始
     * @param size 每页条数，上限为 {@link PageQuery#MAX_SIZE}
     * @return 包含切片和总数的分页响应
     * @throws ApiException 分页参数超出范围、知识库不可访问或文档不存在时抛出
     */
    @GetMapping
    @Operation(summary = "分页查询文档切片", description = "按编号和标识升序返回最近一次成功发布的切片。从未发布时返回空页。")
    @ApiResponse(responseCode = "200", description = "文档切片分页结果", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库、文档标识或分页参数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)),
            headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "Bearer 认证响应头",
                    schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "知识库或文档不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<PageResult<KnowledgeDocumentChunkResponse>> list(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam("documentId") UUID documentId,
            @Parameter(description = "页码，从 1 开始", schema = @Schema(minimum = "1"))
            @RequestParam(name = "page", defaultValue = "" + PageQuery.DEFAULT_PAGE) int page,
            @Parameter(description = "每页条数", schema = @Schema(minimum = "1", maximum = "" + PageQuery.MAX_SIZE))
            @RequestParam(name = "size", defaultValue = "" + PageQuery.DEFAULT_SIZE) int size) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        return ApiResult.success(chunkService.list(ownerAccountId, knowledgeBaseId, documentId, new PageQuery(page, size)),
                "查询成功");
    }
}
