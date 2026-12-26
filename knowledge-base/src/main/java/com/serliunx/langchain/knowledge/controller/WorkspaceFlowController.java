package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.WorkspaceFlow.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.WorkspaceFlowService;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.framework.permission.RequirePermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 提供任务与知识维护平台接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="任务与知识维护")
@RestController
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/workflows")
@RequiredArgsConstructor
public class WorkspaceFlowController {
    private final WorkspaceFlowService service;

    /** 筛选后台任务。 */
    @Operation(summary="筛选后台任务")
    @RequirePermission({"kb:tasks"})
    @GetMapping("/tasks")
    public ApiResult<PageResult<Item>> tasks(@Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size,
            @Parameter(description="知识库") @RequestParam(name="knowledgeBaseId",required=false) UUID knowledgeBaseId,
            @Parameter(description="类型") @RequestParam(name="kind",required=false) String kind,
            @Parameter(description="状态") @RequestParam(name="state",required=false) String state,
            @Parameter(description="名称") @RequestParam(name="name",required=false) String name) {
        return ApiResult.success(service.tasks(SessionContext.requireAccountId(), new PageQuery(page, size), knowledgeBaseId, kind, state, name), "操作成功");
    }

    /** 控制后台任务。 */
    @Operation(summary="控制后台任务")
    @RequirePermission({"kb:tasks","kb:rebuild"})
    @PostMapping("/tasks")
    public ApiResult<Void> change(@RequestBody Change body) {
        service.change(SessionContext.requireAccountId(), body);
        return ApiResult.success(null, "操作成功");
    }

    /** 查看通知。 */
    @Operation(summary="查看通知")
    @RequirePermission({"kb:tasks"})
    @GetMapping("/notices")
    public ApiResult<PageResult<Notice>> notices(@Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size,
            @Parameter(description="仅未读") @RequestParam(name="unread",required=false) Boolean unread) {
        return ApiResult.success(service.notices(SessionContext.requireAccountId(), new PageQuery(page, size), unread), "操作成功");
    }

    /** 标记通知已读。 */
    @Operation(summary="标记通知已读")
    @RequirePermission({"kb:tasks"})
    @PostMapping("/notices")
    public ApiResult<Void> mark(@RequestBody Receipt body) {
        service.mark(SessionContext.requireAccountId(), body);
        return ApiResult.success(null, "操作成功");
    }

    /** 查看文档自定义属性与有效期。 */
    @Operation(summary="查看文档自定义属性与有效期")
    @RequirePermission({"document:read"})
    @GetMapping("/metadata")
    public ApiResult<Metadata> metadata(@Parameter(description="知识库") @RequestParam(name="knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description="文档") @RequestParam(name="documentId") UUID documentId) {
        return ApiResult.success(service.metadata(SessionContext.requireAccountId(), knowledgeBaseId, documentId), "操作成功");
    }

    /** 修改文档自定义属性与有效期。 */
    @Operation(summary="修改文档自定义属性与有效期")
    @RequirePermission({"document:update"})
    @PutMapping("/metadata")
    public ApiResult<Metadata> update(@RequestBody Metadata body) {
        return ApiResult.success(service.update(SessionContext.requireAccountId(), body), "操作成功");
    }

    /** 读取可编辑原文。 */
    @Operation(summary="读取可编辑原文")
    @RequirePermission({"document:read","document:download"})
    @GetMapping("/text")
    public ApiResult<Text> text(@Parameter(description="文件标识") @RequestParam(name="fileId") UUID fileId) {
        return ApiResult.success(service.text(SessionContext.requireAccountId(), fileId), "操作成功");
    }

    /** 保存文本为新文件版本。 */
    @Operation(summary="保存文本为新文件版本")
    @RequirePermission({"document:download","document:update","document:upload"})
    @PutMapping("/text")
    public ApiResult<Text> save(@RequestBody Text body) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(), body), "操作成功");
    }
}
