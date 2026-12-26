package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.LibraryCare.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.LibraryCareService;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.framework.permission.RequirePermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 文档发布与个人工作区的平台入口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="文档发布与个人工作区")
@SecurityRequirement(name="bearerAuth")
@RestController
@RequestMapping("/api/workspace")
@RequiredArgsConstructor
public class LibraryCareController {
    private final LibraryCareService service;

    /** 查询资料发布策略。 */
    @Operation(summary="查询资料发布策略")
    @GetMapping("/publication")
    @RequirePermission({"kb:review","kb:list"})
    public ApiResult<Publication> config(@Parameter(description="知识库标识") @RequestParam(name="knowledgeBaseId") UUID knowledgeBaseId) {
        return ApiResult.success(service.config(SessionContext.requireAccountId(), knowledgeBaseId), "操作成功");
    }

    /** 配置新版本的审核要求。 */
    @Operation(summary="配置新版本的审核要求")
    @PutMapping("/publication")
    @RequirePermission({"kb:review","kb:update"})
    public ApiResult<Void> configure(@RequestBody Publication input) {
        service.configure(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 查询文档审核队列。 */
    @Operation(summary="查询文档审核队列")
    @GetMapping("/reviews")
    @RequirePermission({"kb:review","document:read"})
    public ApiResult<PageResult<Review>> reviews(@Parameter(description="知识库标识") @RequestParam(name="knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description="审核状态") @RequestParam(name="state",required=false) String state,
            @Parameter(description="名称关键词") @RequestParam(name="q",required=false) String q,
            @Parameter(description="页码，从 1 开始") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数，上限 100") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.reviews(SessionContext.requireAccountId(), knowledgeBaseId, state, q, new PageQuery(page,size)), "操作成功");
    }

    /** 提交审核、发布或归档。 */
    @Operation(summary="提交审核、发布或归档")
    @PostMapping("/reviews")
    @RequirePermission({"kb:review","document:update"})
    public ApiResult<Void> decide(@RequestBody Decision input) {
        service.decide(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 设置索引任务优先级。 */
    @Operation(summary="设置索引任务优先级")
    @PutMapping("/priority")
    @RequirePermission({"kb:tasks","kb:rebuild"})
    public ApiResult<Void> priority(@RequestBody Priority input) {
        service.priority(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 获取个人工作区配置。 */
    @Operation(summary="获取个人工作区配置")
    @GetMapping("/preferences")
    @RequirePermission({"kb:workspace"})
    public ApiResult<Preferences> preferences() {
        return ApiResult.success(service.preferences(SessionContext.requireAccountId()), "操作成功");
    }

    /** 保存个人工作区配置。 */
    @Operation(summary="保存个人工作区配置")
    @PutMapping("/preferences")
    @RequirePermission({"kb:workspace"})
    public ApiResult<Void> save(@RequestBody Preferences input) {
        service.save(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 在当前账号获准的资源中查找。 */
    @Operation(summary="在当前账号获准的资源中查找")
    @GetMapping("/find")
    @RequirePermission({"kb:workspace"})
    public ApiResult<PageResult<Found>> find(@Parameter(description="搜索关键词") @RequestParam(name="q") String q,
            @Parameter(description="资源类型") @RequestParam(name="kind",required=false) String kind,
            @Parameter(description="页码，从 1 开始") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数，上限 100") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.find(SessionContext.requireAccountId(), q, kind, new PageQuery(page,size)), "操作成功");
    }

    /** 查询本人的回收站。 */
    @Operation(summary="查询本人的回收站")
    @GetMapping("/trash")
    @RequirePermission({"kb:trash"})
    public ApiResult<PageResult<BinItem>> list(@Parameter(description="资源类型") @RequestParam(name="kind",required=false) String kind,
            @Parameter(description="名称关键词") @RequestParam(name="q",required=false) String q,
            @Parameter(description="页码，从 1 开始") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数，上限 100") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.list(SessionContext.requireAccountId(), kind, q, new PageQuery(page,size)), "操作成功");
    }

    /** 批量移入回收站。 */
    @Operation(summary="批量移入回收站")
    @PostMapping("/trash")
    @RequirePermission({"kb:trash"})
    public ApiResult<Void> move(@RequestBody Move input) {
        service.move(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 批量恢复或永久清除。 */
    @Operation(summary="批量恢复或永久清除")
    @PostMapping("/trash/resolve")
    @RequirePermission({"kb:trash"})
    public ApiResult<Void> resolve(@RequestBody Resolve input) {
        service.resolve(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 输出对应命中版本的原件，下载时重新校验归属。 */
    @GetMapping("/original")
    @Operation(summary="下载指定来源版本的原件")
    @RequirePermission({"document:read","document:download"})
    public void original(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
                         @Parameter(description="文档标识") @RequestParam("documentId") UUID document,
                         @Parameter(description="原件版本号") @RequestParam("version") int version,
                         jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        var file=service.original(SessionContext.requireAccountId(),library,document,version);
        try(var content=file.content()) {
            response.setHeader("Cache-Control","private, no-store");
            response.setContentType("application/octet-stream");
            response.setHeader("Content-Disposition",org.springframework.http.ContentDisposition.attachment()
                    .filename(file.name(),java.nio.charset.StandardCharsets.UTF_8).build().toString());
            response.setContentLengthLong(file.size());
            content.transferTo(response.getOutputStream());
        }
    }
}
