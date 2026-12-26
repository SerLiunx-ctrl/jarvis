package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.service.CollaborationService;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 提供知识库协作的协作平台接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/collaboration")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "知识库协作")
public class CollaborationController {
    private final CollaborationService service;

    /** 查询本人拥有和获准协作的知识库。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询本人拥有和获准协作的知识库")
    @GetMapping("/libraries")
    public ApiResult<PageResult<Library>> libraries(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId", required = false) UUID knowledgeBaseId,
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.libraries(SessionContext.requireAccountId(), knowledgeBaseId, name, new PageQuery(page, size)), "查询成功");
    }

    /** 按协作权限查询有效文档。 */
    @RequirePermission({"collaboration:use", "document:read"})
    @Operation(summary = "按协作权限查询有效文档")
    @GetMapping("/documents")
    public ApiResult<PageResult<Doc>> documents(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.documents(SessionContext.requireAccountId(), knowledgeBaseId, name, new PageQuery(page, size)), "查询成功");
    }

    /** 查询可读文档中的已发布正文。 */
    @RequirePermission({"collaboration:use", "document:read", "chunk:read"})
    @Operation(summary = "查询可读文档中的已发布正文")
    @GetMapping("/chunks")
    public ApiResult<PageResult<Excerpt>> chapters(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam(name = "documentId") UUID documentId,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.chapters(SessionContext.requireAccountId(), knowledgeBaseId, documentId, new PageQuery(page, size)), "查询成功");
    }

    /** 在获准的文档范围执行混合检索。 */
    @RequirePermission({"collaboration:use", "kb:search", "document:read"})
    @Operation(summary = "在获准的文档范围执行混合检索")
    @PostMapping("/search")
    public ApiResult<List<KnowledgeSearchMatch>> search(
            @RequestBody Question input) {
        return ApiResult.success(service.search(SessionContext.requireAccountId(), input), "操作成功");
    }

    /** 上传文档到协作库并计入所有者额度。 */
    @RequirePermission({"collaboration:use", "document:upload"})
    @Operation(summary = "上传文档到协作库并计入所有者额度")
    @PostMapping(path = "/documents", consumes = "multipart/form-data")
    public ApiResult<UUID> upload(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId") UUID knowledgeBaseId,
            @RequestPart("file") MultipartFile file) {
        return ApiResult.success(service.upload(SessionContext.requireAccountId(), knowledgeBaseId, file), "操作成功");
    }

    /** 重建可编辑文档的索引。 */
    @RequirePermission({"collaboration:use", "kb:rebuild"})
    @Operation(summary = "重建可编辑文档的索引")
    @PostMapping("/documents/reindex")
    public ApiResult<Void> reindex(
            @RequestBody DocumentInput input) {
        service.reindex(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 移除文档引用并保留原件。 */
    @RequirePermission({"collaboration:use", "document:delete"})
    @Operation(summary = "移除文档引用并保留原件")
    @DeleteMapping("/documents")
    public ApiResult<Void> unlink(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam(name = "documentId") UUID documentId) {
        service.unlink(SessionContext.requireAccountId(), knowledgeBaseId, documentId);
        return ApiResult.success(null, "操作成功");
    }

    /** 查询库级协作者或文档白名单。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询库级协作者或文档白名单")
    @GetMapping("/grants")
    public ApiResult<PageResult<Grant>> grants(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文档标识") @RequestParam(name = "documentId", required = false) UUID documentId,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.grants(SessionContext.requireAccountId(), knowledgeBaseId, documentId, new PageQuery(page, size)), "查询成功");
    }

    /** 添加协作者或调整角色。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "添加协作者或调整角色")
    @PutMapping("/grants")
    public ApiResult<Void> grant(
            @RequestBody GrantInput input) {
        service.grant(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 收回指定协作授权。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "收回指定协作授权")
    @DeleteMapping("/grants")
    public ApiResult<Void> revoke(
            @Parameter(description = "授权标识") @RequestParam(name = "grantId") UUID grantId) {
        service.revoke(SessionContext.requireAccountId(), grantId);
        return ApiResult.success(null, "操作成功");
    }

    /** 切换文档可见性。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "切换文档可见性")
    @PutMapping("/visibility")
    public ApiResult<Void> restrict(
            @RequestBody Restriction input) {
        service.restrict(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 提交访问申请。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "提交访问申请")
    @PostMapping("/requests")
    public ApiResult<Void> apply(
            @RequestBody Apply input) {
        service.apply(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 查询本人提交或待审批的申请。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询本人提交或待审批的申请")
    @GetMapping("/requests")
    public ApiResult<PageResult<AccessRequest>> requests(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId", required = false) UUID knowledgeBaseId,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.requests(SessionContext.requireAccountId(), knowledgeBaseId, new PageQuery(page, size)), "查询成功");
    }

    /** 审批协作申请。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "审批协作申请")
    @PostMapping("/requests/review")
    public ApiResult<Void> review(
            @RequestBody Review input) {
        service.review(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }
}
