package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource;
import com.serliunx.langchain.knowledge.service.KnowledgeSourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供账号级数据源管理、网页导入和任务提交接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequestMapping("/api/data-sources")
@Tag(name = "数据源同步")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "400", description = "来源、同步间隔或分页参数无效")
@ApiResponse(responseCode = "401", description = "请登录或重新登录")
@ApiResponse(responseCode = "404", description = "数据源或知识库不存在")
@ApiResponse(responseCode = "503", description = "登录会话暂不可用")
public class KnowledgeSourceController {
    private final KnowledgeSourceService service;

    KnowledgeSourceController(KnowledgeSourceService service) {
        this.service = service;
    }

    /** 获取当前账号可用的主机名和只读连接别名。 */
    @RequirePermission("source:manage")
    @GetMapping("/options")
    @Operation(summary = "获取可用主机和连接")
    @ApiResponse(responseCode = "200", description = "可选主机和连接别名", useReturnTypeSchema = true)
    public ApiResult<KnowledgeSource.Options> options() {
        return ApiResult.success(service.options(SessionContext.requireAccountId()), "查询成功");
    }

    /**
     * 查询当前账号已配置的数据源及其同步状态。
     *
     * @param knowledgeBaseId 可选的目标知识库标识
     * @param page 页码
     * @param size 每页条数
     * @return 当前页和总数
     */
    @RequirePermission("source:manage")
    @GetMapping
    @Operation(summary = "分页查询数据源与同步结果")
    @ApiResponse(responseCode = "200", description = "数据源分页结果", useReturnTypeSchema = true)
    public ApiResult<PageResult<KnowledgeSource>> list(
            @Parameter(description = "可选知识库标识") @RequestParam(value = "knowledgeBaseId", required = false) UUID knowledgeBaseId,
            @Parameter(description = "页码，从 1 开始") @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100") @RequestParam(value = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.list(SessionContext.requireAccountId(), knowledgeBaseId,
                new PageQuery(page, size)), "查询成功");
    }

    /**
     * 配置网页、Git 分支归档、S3 桶或 WebDAV 目录的只读导入。
     *
     * @param request 来源和调度参数
     * @return 等待同步的数据源
     */
    @RequirePermission({"source:manage", "document:upload"})
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "新增数据源并安排首次导入", description = "导入的文件可选自动引用至同账号知识库。")
    @ApiResponse(responseCode = "201", description = "已创建并排队", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "同一目标已配置此数据源")
    public ApiResult<KnowledgeSource> create(@RequestBody KnowledgeSource.Create request) {
        return ApiResult.success(service.create(SessionContext.requireAccountId(), request), "已创建数据源并排队");
    }

    /**
     * 更新名称和自动同步时间，设为零停止自动同步。
     *
     * @param request 数据源标识和更新参数
     * @return 修改后的设置
     */
    @RequirePermission("source:manage")
    @PutMapping
    @Operation(summary = "调整数据源名称和同步频率")
    @ApiResponse(responseCode = "200", description = "已保存设置", useReturnTypeSchema = true)
    public ApiResult<KnowledgeSource> update(@RequestBody KnowledgeSource.Update request) {
        return ApiResult.success(service.update(SessionContext.requireAccountId(), request), "已更新");
    }

    /**
     * 安排一次手动同步。
     *
     * @param request 数据源标识
     * @return 排队后的数据源
     */
    @RequirePermission({"source:manage", "document:upload"})
    @PostMapping("/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "手动提交同步")
    @ApiResponse(responseCode = "202", description = "已排队", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "已有同步任务")
    public ApiResult<KnowledgeSource> sync(@RequestBody KnowledgeSource.Sync request) {
        return ApiResult.success(service.sync(SessionContext.requireAccountId(), request.sourceId()), "同步已排队");
    }

    /**
     * 移除数据源配置，保留原有文件及引用。
     *
     * @param sourceId 账号数据源标识
     * @return 空数据的成功响应
     */
    @RequirePermission("source:manage")
    @DeleteMapping
    @Operation(summary = "移除数据源并保留已导入的文件")
    @ApiResponse(responseCode = "200", description = "已移除配置", useReturnTypeSchema = true)
    public ApiResult<Void> delete(@Parameter(description = "数据源标识") @RequestParam("sourceId") UUID sourceId) {
        service.delete(SessionContext.requireAccountId(), sourceId);
        return ApiResult.success(null, "已移除数据源");
    }
}
