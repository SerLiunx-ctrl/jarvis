package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.dto.ApplicationControls.*;
import com.serliunx.langchain.knowledge.service.OpenLibraryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

import static com.serliunx.langchain.knowledge.controller.KnowledgeOpenApiController.requireApplication;

/**
 * 开放应用批量导入、游标增量同步、索引和模型状态查询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="开放接口 · 批量导入和增量同步")
@RestController
@RequestMapping("/api/open/v1/knowledge-bases")
@RequiredArgsConstructor
public class OpenLibraryController {
    private final OpenLibraryService service;

    /** 一次上传一组文件，独立异步索引，失败时回滚本次提交。 */
    @RequirePermission({"open:document:import","open:document:upload"})
    @PostMapping(path="/documents/imports",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary="批量上传并异步索引",description="重复使用 files 字段提交 1 至 20 个文件，共用切片设置。批次提交成功后各自独立处理。")
    public ApiResult<Batch> submit(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="一组文档文件") @RequestPart("files") List<MultipartFile> files,
            @Parameter(description="切片长度") @RequestParam(name="chunkSizeCharacters",required=false) Integer chunkSize,
            @Parameter(description="切片重叠") @RequestParam(name="chunkOverlapCharacters",required=false) Integer overlap) {
        return ApiResult.success(service.submit(requireApplication(),library,files,chunkSize,overlap),"批量导入已提交");
    }

    /** 查询当前应用的导入批次和各个文档进度。 */
    @RequirePermission({"open:document:import","open:document:detail"})
    @GetMapping("/documents/imports")
    @Operation(summary="查询批量导入进度",description="返回每个文档的当前进度。批次保留 32 天，需对所有文档仍有权限。")
    public ApiResult<Batch> progress(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="导入批次标识") @RequestParam("importId") UUID id) {
        return ApiResult.success(service.progress(requireApplication(),library,id),"查询成功");
    }

    /** 顺序读取游标之后的变更事件。 */
    @RequirePermission("open:changes")
    @GetMapping("/changes")
    @Operation(summary="增量获取文档变更",description="不传 cursor 只获取当前进度。先取进度再进行全量同步，后续携带 nextCursor 获取新变更。")
    public ApiResult<Feed> changes(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
           @Parameter(description="上次返回的游标") @RequestParam(name="cursor",required=false) Long cursor,
           @Parameter(description="变更数量上限，1 至 100") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.changes(requireApplication(),library,cursor,size),"查询成功");
    }

    /** 获取开放范围的索引情况，可选核验向量模型连接。 */
    @RequirePermission("open:health")
    @GetMapping("/health")
    @Operation(summary="查询知识库服务状态",description="主动探测模型时需同时具有检索授权，消耗一次检索额度。")
    public ApiResult<Health> health(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
           @Parameter(description="是否向模型发送固定探测文本") @RequestParam(name="probe",defaultValue="false") boolean probe) {
        return ApiResult.success(service.health(requireApplication(),library,probe),"查询成功");
    }
}
