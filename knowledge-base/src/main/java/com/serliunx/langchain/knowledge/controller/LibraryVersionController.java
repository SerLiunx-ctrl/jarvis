package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.LibraryVersions.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.LibraryVersionService;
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
 * 提供知识库快照与发布平台接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="知识库快照与发布")
@RestController
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/library-versions")
@RequiredArgsConstructor
public class LibraryVersionController {
    private final LibraryVersionService service;

    /** 分页查看快照。 */
    @Operation(summary="分页查看快照")
    @RequirePermission({"kb:versions","kb:list"})
    @GetMapping("")
    public ApiResult<PageResult<Snapshot>> list(@Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页数量") @RequestParam(name="size",defaultValue="20") int size,
            @Parameter(description="知识库") @RequestParam(name="knowledgeBaseId") UUID knowledgeBaseId) {
        return ApiResult.success(service.list(SessionContext.requireAccountId(), new PageQuery(page, size), knowledgeBaseId), "操作成功");
    }

    /** 保存当前原件、设置和索引快照。 */
    @Operation(summary="保存当前原件、设置和索引快照",description="仅可保存已发布且索引与原件版本一致的文档。")
    @RequirePermission({"kb:versions","document:read","document:download","chunk:read"})
    @PostMapping("")
    public ApiResult<Snapshot> create(@RequestBody Create body) {
        return ApiResult.success(service.create(SessionContext.requireAccountId(), body), "操作成功");
    }

    /** 对比目标版本与当前知识库。 */
    @Operation(summary="对比目标版本与当前知识库")
    @RequirePermission({"kb:versions","document:read"})
    @GetMapping("/diff")
    public ApiResult<Diff> diff(@Parameter(description="知识库") @RequestParam(name="knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description="快照") @RequestParam(name="versionId") UUID versionId) {
        return ApiResult.success(service.diff(SessionContext.requireAccountId(), knowledgeBaseId, versionId), "操作成功");
    }

    /** 回滚或发布快照到当前库。 */
    @Operation(summary="回滚或发布快照到当前库",description="当前库开启审核或敏感保护时，恢复原件后重新送审或索引，另需重建权限，不能直接导入人工切片。")
    @RequirePermission({"kb:versions","kb:update","kb:strategy","document:upload","document:delete","document:update","chunk:edit"})
    @PostMapping("/apply")
    public ApiResult<Restored> apply(@RequestBody Apply body) {
        return ApiResult.success(service.apply(SessionContext.requireAccountId(), body), "操作成功");
    }

    /** 删除未发布版本。 */
    @Operation(summary="删除未发布版本")
    @RequirePermission({"kb:versions","kb:update"})
    @DeleteMapping("")
    public ApiResult<Void> remove(@Parameter(description="知识库") @RequestParam(name="knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description="快照") @RequestParam(name="versionId") UUID versionId) {
        service.remove(SessionContext.requireAccountId(), knowledgeBaseId, versionId);
        return ApiResult.success(null, "操作成功");
    }
}
