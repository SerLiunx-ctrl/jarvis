package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.*;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.IndexWorkspace.*;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import com.serliunx.langchain.knowledge.service.IndexWorkspaceService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.ResourceQuotaCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;
import java.io.IOException;

/**
 * 提供知识库文档批量操作、切片维护与整库索引任务接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/knowledge-bases")
@Tag(name="知识库索引维护")
@SecurityRequirement(name="bearerAuth")
public class IndexWorkspaceController {
    private final IndexWorkspaceService workspace;
    private final AccessPolicyService access;

    /** 批量维护同库文档，返回操作数量。 */
    @Operation(summary="批量引用、移除、重试或重建文档", description="按操作分别校验上传、删除或重建权限。")
    @RequirePermission({})
    @PostMapping("/documents/batch")
    public ApiResult<Integer> batch(@RequestBody Batch request) {
        UUID accountId = SessionContext.requireAccountId();
        String permission = switch (request.action()) {
            case "LINK" -> "document:upload";
            case "UNLINK" -> "document:delete";
            case "RETRY", "REINDEX" -> "kb:rebuild";
            case null, default -> throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST,
                    "批量操作类型无效");
        };
        access.require(accountId, permission);
        return ApiResult.success(workspace.batch(accountId,request),"批量处理成功");
    }

    /** 查询库内所有切片，包含未启用项。 */
    @Operation(summary="分页读取文档切片及维护版本")
    @RequirePermission("chunk:read")
    @GetMapping("/documents/chunks/manage")
    public ApiResult<Editor> editor(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID kb,
            @Parameter(description="文档标识") @RequestParam("documentId") UUID doc,
            @Parameter(description="正文包含的文字") @RequestParam(name="term",required=false) String term,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(workspace.editor(SessionContext.requireAccountId(),kb,doc,new PageQuery(page,size),term),"查询成功");
    }

    /** 单次维护切片，原子替换内容和向量。 */
    @Operation(summary="修改切片、合并下一片、切换状态、重新向量化或恢复自动切分")
    @RequirePermission("chunk:edit")
    @PostMapping("/documents/chunks/manage")
    public ApiResult<Void> edit(@RequestBody Edit request) {
        workspace.edit(SessionContext.requireAccountId(),request);
        return ApiResult.success(null,"切片已更新");
    }

    /** 上传前按目标设置解析并分页预览，不保存文件。 */
    @Operation(summary="预览文件切片效果")
    @RequirePermission("document:upload")
    @PostMapping(path="/documents/preview",consumes="multipart/form-data")
    public ApiResult<PageResult<TextChunk>> preview(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID kb,
            @RequestPart("file") MultipartFile file,
            @Parameter(description="使用知识库语义切片及图像设置，每次请求可能调用模型，默认关闭")
            @RequestParam(name="smart",defaultValue="false") boolean smart,
            @Parameter(description="单片字符上限") @RequestParam(name="chunkSizeCharacters",required=false) Integer length,
            @Parameter(description="重叠长度") @RequestParam(name="chunkOverlapCharacters",required=false) Integer overlap,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) throws IOException {
        UUID owner = SessionContext.requireAccountId();
        long cap = access.limit(owner, "fileBytes");
        if (cap >= 0 && file.getSize() > cap) throw ResourceQuotaCode.FILE_BYTES.failure();
        try (var input = file.getInputStream()) {
            return ApiResult.success(workspace.preview(owner,kb,file.getOriginalFilename(),input,
                    length,overlap,smart,new PageQuery(page,size)), "切片预览成功");
        }
    }

    /** 在后台构建新索引，成功后统一切换。 */
    @Operation(summary="整库重建或迁移模型",description="旧索引保持在线，发布时若库或文档发生变化则取消切换")
    @RequirePermission("kb:rebuild")
    @PostMapping("/rebuild")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<Job> migrate(@RequestBody Migration request) {
        return ApiResult.success(workspace.migrate(SessionContext.requireAccountId(),request),"已提交整库重建");
    }

    /** 分页查询当前账号的整库任务。 */
    @Operation(summary="查询整库任务进度")
    @RequirePermission("kb:list")
    @GetMapping("/rebuild")
    public ApiResult<PageResult<Job>> jobs(
            @Parameter(description="可选知识库标识") @RequestParam(name="knowledgeBaseId",required=false) UUID kb,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(workspace.jobs(SessionContext.requireAccountId(),kb,new PageQuery(page,size)),"查询成功");
    }
}
