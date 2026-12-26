package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.*;
import com.serliunx.langchain.knowledge.dto.Processing.*;
import com.serliunx.langchain.knowledge.service.ProcessingService;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.util.*;

/**
 * 提供解析设置、规则模板、敏感项检查、原文校正和受限 ZIP 导入平台接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@Tag(name="知识库解析流水线")
@SecurityRequirement(name="bearerAuth")
@RequestMapping("/api/processing")
@RequiredArgsConstructor
public class ProcessingController {
    private final ProcessingService service;

    /** 查看当前库解析规则。 */
    @GetMapping
    @RequirePermission({"kb:processing","kb:list"})
    @Operation(summary="查询当前知识库解析规则")
    public ApiResult<Settings> settings(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library) {
        return ApiResult.success(service.settings(SessionContext.requireAccountId(),library),"查询成功");
    }

    /** 按规则修订标识保存，修改保护策略时重新审核或索引。 */
    @PutMapping
    @RequirePermission({"kb:processing","kb:update"})
    @Operation(summary="更新解析规则",description="更改非提示类策略会隐藏原有索引并重新排队，审核模式下提交为草稿。")
    public ApiResult<Settings> save(@RequestBody Settings input) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(),input),"已保存解析规则");
    }

    /** 分页查看账号模板。 */
    @GetMapping("/templates")
    @RequirePermission("kb:processing")
    @Operation(summary="分页查询个人模板")
    public ApiResult<PageResult<Template>> templates(
            @Parameter(description="名称包含文字") @RequestParam(name="name",required=false) String name,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.templates(SessionContext.requireAccountId(),name,new PageQuery(page,size)),"查询成功");
    }

    /** 将规则另存为模板或更新现有模板。 */
    @PostMapping("/templates")
    @RequirePermission("kb:processing")
    @Operation(summary="新增或更新个人模板")
    public ApiResult<Template> template(@RequestBody Template template) {
        return ApiResult.success(service.saveTemplate(SessionContext.requireAccountId(),template),"已保存模板");
    }

    /** 删除账号持有的模板。 */
    @DeleteMapping("/templates")
    @RequirePermission("kb:processing")
    @Operation(summary="删除个人模板")
    public ApiResult<Void> removeTemplate(@Parameter(description="模板标识") @RequestParam("templateId") UUID id) {
        service.removeTemplate(SessionContext.requireAccountId(),id);
        return ApiResult.success(null,"已删除模板");
    }

    /** 读取单个库敏感检查结果，仅包含类别及出现次数。 */
    @GetMapping("/reports")
    @RequirePermission({"kb:processing","document:read"})
    @Operation(summary="分页查询文档敏感检查记录")
    public ApiResult<PageResult<Report>> reports(
            @Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="文档名称") @RequestParam(name="name",required=false) String name,
            @Parameter(description="仅查询已检测且命中或未命中的文档") @RequestParam(name="detected",required=false) Boolean detected,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.reports(SessionContext.requireAccountId(),library,name,detected,new PageQuery(page,size)),"查询成功");
    }

    /** 按原件版本读取文本，涉及个人信息时仍须具备下载权限。 */
    @GetMapping("/draft")
    @RequirePermission({"document:read","document:download","document:correct"})
    @Operation(summary="读取切片前校正正文",description="可能包含原件中的敏感信息，最多 100 万字符。")
    public ApiResult<Draft> draft(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
                                  @Parameter(description="文档标识") @RequestParam("documentId") UUID id,
                                  jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return ApiResult.success(service.draft(SessionContext.requireAccountId(),library,id),"读取成功");
    }

    /** 保存校正后正文并排队，或恢复自动解析。 */
    @PutMapping("/draft")
    @RequirePermission({"document:correct","document:download","document:update","kb:rebuild"})
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary="保存本库校正正文并重新索引",description="正文采用 Markdown，传 null 恢复原件自动解析。审核库会回到草稿。")
    public ApiResult<Void> correct(@RequestBody Draft input) {
        service.correct(SessionContext.requireAccountId(),input);
        return ApiResult.success(null,"已提交校正");
    }

    /** 按所属账号批量下载，临时归档在响应结束时清理。 */
    @PostMapping("/archive/download")
    @RequirePermission({"document:download","document:read","kb:tasks"})
    @Operation(summary="下载多份原件",description="先核对全部文件归属，以 ZIP 输出所选版本，重名自动编号。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200",description="原件压缩包",
            content=@io.swagger.v3.oas.annotations.media.Content(mediaType="application/zip",
                    schema=@io.swagger.v3.oas.annotations.media.Schema(type="string",format="binary")))
    public void download(@RequestBody Download input,jakarta.servlet.http.HttpServletResponse response) throws IOException {
        var path=service.download(SessionContext.requireAccountId(),input);
        try {
            response.setContentType("application/zip");
            response.setHeader("Content-Disposition","attachment; filename=jarvis-files.zip");
            response.setHeader("Cache-Control","no-store");
            response.setContentLengthLong(java.nio.file.Files.size(path));
            java.nio.file.Files.copy(path,response.getOutputStream());
        } finally {
            java.nio.file.Files.deleteIfExists(path);
        }
    }

    /** 校验整包，逐项导入并记录导入失败原因。 */
    @PostMapping(value="/archive",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission({"document:archive-upload","document:upload","document:update"})
    @Operation(summary="导入 ZIP 并保留目录",description="展开上限 64 MiB，最多 100 个文件。禁止不安全路径和嵌套归档。按文件独立提交。")
    public ApiResult<List<Imported>> archive(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="UTF-8 文件名的 ZIP 包") @RequestPart("file") MultipartFile file) throws IOException {
        try (var stream=file.getInputStream()) {
            return ApiResult.success(service.importZip(SessionContext.requireAccountId(),library,stream),"导入完成，请核对各项结果");
        }
    }
}
