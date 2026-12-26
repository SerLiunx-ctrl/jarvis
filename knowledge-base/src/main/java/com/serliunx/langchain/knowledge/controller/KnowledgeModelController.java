package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.*;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.ModelDirectory.*;
import com.serliunx.langchain.knowledge.service.KnowledgeModelService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

/**
 * 提供受管理员保护的模型目录和普通账号的知识库智能选项。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@Tag(name="模型中心",description="管理接口仅供超级管理员使用，普通账号只获取启用模型清单并配置自己的知识库")
@SecurityRequirement(name="bearerAuth")
public class KnowledgeModelController {
    private final KnowledgeModelService service;

    /** 查询管理端模型连接和计量统计。 */
    @RequirePermission("system:admin")
    @GetMapping("/api/admin/models")
    @Operation(summary="查询模型目录及近三十天调用量")
    public ApiResult<PageResult<Item>> list(
            @Parameter(description="模型类型") @RequestParam(name="kind",required=false) String kind,
            @Parameter(description="模型名称") @RequestParam(name="name",required=false) String name,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.list(kind,name,new PageQuery(page,size)),"查询成功");
    }

    /** 注册受信任的模型服务。 */
    @RequirePermission("system:admin")
    @PostMapping("/api/admin/models")
    @Operation(summary="注册模型")
    public ApiResult<Item> add(@RequestBody Input data) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(),data,true),"模型已注册");
    }

    /** 更换凭证、连接或其他可编辑选项。 */
    @RequirePermission("system:admin")
    @PutMapping("/api/admin/models")
    @Operation(summary="更新模型配置或启停模型")
    public ApiResult<Item> update(@RequestBody Input data) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(),data,false),"模型已更新");
    }

    /** 删除未被使用的配置。 */
    @RequirePermission("system:admin")
    @DeleteMapping("/api/admin/models")
    @Operation(summary="删除模型")
    public ApiResult<Void> delete(@Parameter(description="模型标识") @RequestParam("modelId") UUID id) {
        service.delete(SessionContext.requireAccountId(),id);
        return ApiResult.success(null,"模型已删除");
    }

    /** 通过服务端读取 Ollama 标签。 */
    @RequirePermission("system:admin")
    @PostMapping("/api/admin/models/discover")
    @Operation(summary="发现 Ollama 已安装模型")
    public ApiResult<List<String>> discover(@RequestBody Discovery request) {
        return ApiResult.success(service.discover(SessionContext.requireAccountId(),request.endpoint()),"已获取模型清单");
    }

    /** 进行一次真实请求验证模型能力。 */
    @RequirePermission("system:admin")
    @PostMapping("/api/admin/models/health")
    @Operation(summary="检测模型健康状态")
    public ApiResult<Item> health(@RequestBody Check request) {
        return ApiResult.success(service.probe(SessionContext.requireAccountId(),request.modelId()),"检测完成");
    }

    /** 分页查看模型调用历史。 */
    @RequirePermission("system:admin")
    @GetMapping("/api/admin/models/calls")
    @Operation(summary="查询模型调用与估算费用")
    public ApiResult<PageResult<Call>> calls(
            @Parameter(description="模型标识") @RequestParam(name="modelId",required=false) UUID id,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.calls(id,new PageQuery(page,size)),"查询成功");
    }

    /** 供知识库设置使用的安全模型列表。 */
    @RequirePermission("kb:list")
    @GetMapping("/api/models")
    @Operation(summary="查询可用模型，不含服务端连接与密钥")
    public ApiResult<PageResult<Choice>> choices(
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.choices(new PageQuery(page,size)),"查询成功");
    }

    /** 查询知识库独立的模型与智能索引设置。 */
    @RequirePermission("kb:list")
    @GetMapping("/api/models/settings")
    @Operation(summary="查询知识库智能设置")
    public ApiResult<Intelligence> settings(
            @Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID id) {
        return ApiResult.success(service.settings(SessionContext.requireAccountId(),id),"查询成功");
    }

    /** 保存知识库智能参数，索引选项在下一次向量化时生效。 */
    @RequirePermission({"kb:update","kb:strategy"})
    @PutMapping("/api/models/settings")
    @Operation(summary="修改知识库智能设置，索引选项在下次重建时生效")
    public ApiResult<Intelligence> settings(@RequestBody Intelligence data) {
        return ApiResult.success(service.saveSettings(SessionContext.requireAccountId(),data),"智能配置已保存");
    }
}
