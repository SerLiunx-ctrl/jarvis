package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.knowledge.service.WorkspaceReportService;
import com.serliunx.langchain.knowledge.dto.WorkspaceReport;
import com.serliunx.langchain.framework.common.web.*;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

/**
 * 为平台提供账号级工作区摘要、数据分布及任务中心。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/workspace")
@Tag(name="工作区统计与任务")
@SecurityRequirement(name="bearerAuth")
public class WorkspaceReportController {
    private final WorkspaceReportService reports;

    /** 返回账号全量汇总。 */
    @RequirePermission("kb:list")
    @GetMapping("/overview")
    @Operation(summary="查询账号资源概览")
    public ApiResult<WorkspaceReport> overview() {
        return ApiResult.success(reports.overview(SessionContext.requireAccountId()),"查询成功");
    }

    /** 返回当前账号所属知识库的资源统计。 */
    @RequirePermission("kb:list")
    @GetMapping("/library")
    @Operation(summary="查询单库引用容量、切片和索引任务数量")
    public ApiResult<WorkspaceReport.Library> library(
            @Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID id) {
        return ApiResult.success(reports.library(SessionContext.requireAccountId(), id), "查询成功");
    }

    /** 查询时间范围内的趋势与当前分布。 */
    @RequirePermission("dashboard:view")
    @GetMapping("/charts")
    @Operation(summary="查询存储、索引、热门库和应用排名")
    public ApiResult<WorkspaceReport.Charts> charts(@Parameter(description="最近天数，1 至 30")
            @RequestParam(name="days",defaultValue="7") int days) {
        return ApiResult.success(reports.charts(SessionContext.requireAccountId(),days),"查询成功");
    }

    /** 按库和索引任务状态筛选。 */
    @RequirePermission("document:read")
    @GetMapping("/tasks")
    @Operation(summary="分页查看文档索引任务")
    public ApiResult<PageResult<WorkspaceReport.Task>> tasks(
            @Parameter(description="知识库标识") @RequestParam(name="knowledgeBaseId",required=false) UUID kb,
            @Parameter(description="任务状态") @RequestParam(name="status",required=false) String status,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(reports.tasks(SessionContext.requireAccountId(),kb,status,new PageQuery(page,size)),"查询成功");
    }
}
