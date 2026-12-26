package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.*;
import com.serliunx.langchain.knowledge.dto.TableAnalysis.*;
import com.serliunx.langchain.knowledge.service.KnowledgeInsightService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 提供知识库表格查询、多跳关系检索和质量诊断，并单独验证开放查询权限。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@Tag(name = "表格查询与知识分析")
@ApiResponse(responseCode = "400", description = "表格、筛选条件或分析参数无效", content = @Content(schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "401", description = "会话或应用凭证无效", content = @Content(schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "403", description = "账号没有对应权限", content = @Content(schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "404", description = "知识库或文档不存在、未授权或当前不可用", content = @Content(schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "429", description = "调用或检索额度不足", content = @Content(schema = @Schema(implementation = ApiResult.class)))
public class KnowledgeInsightController {
    private final KnowledgeInsightService insights;

    /** 注入表格与知识分析服务。 */
    public KnowledgeInsightController(KnowledgeInsightService insights) {
        this.insights = insights;
    }

    /** 按原件名称分页查找当前库内可供分析的表格。 */
    @GetMapping("/api/knowledge-bases/tables")
    @RequirePermission({"kb:table", "document:read", "kb:search"})
    @Operation(summary = "列出可分析的 Excel 文档", security = @SecurityRequirement(name = "bearerAuth"))
    public ApiResult<PageResult<SheetSource>> tables(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "文件名关键词") @RequestParam(name = "name", defaultValue = "") String name,
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页 1 到 100 条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(insights.tables(SessionContext.requireAccountId(), knowledgeBaseId, name,
                new PageQuery(page, size)), "查询成功");
    }

    /** 在当前知识库的有效原表上执行只读筛选、分组或对照。 */
    @PostMapping("/api/knowledge-bases/tables/query")
    @RequirePermission({"kb:table", "document:read", "kb:search"})
    @Operation(summary = "查询、统计或对比 Excel 表格", security = @SecurityRequirement(name = "bearerAuth"),
            description = "支持中文问题与结构化参数。每次成功进入计算阶段的查询占用一次检索额度。")
    public ApiResult<Result> query(@RequestBody Request request) {
        return ApiResult.success(insights.query(SessionContext.requireAccountId(), request), "查询成功");
    }

    /** 在已授权且开启对外访问的同一知识库中执行应用表格查询。 */
    @PostMapping("/api/open/v1/knowledge-bases/tables/query")
    @RequirePermission("open:table:query")
    @Operation(summary = "开放 Excel 结构化查询",
            description = "要求逐库检索和读取文档权限。支持中文问题、精确聚合及同库两表对比，返回分页行和原始单元格范围。")
    public ApiResult<Result> openQuery(@RequestBody Request request) {
        return ApiResult.success(insights.query(KnowledgeOpenApiController.requireApplication(), request), "查询成功");
    }

    /** 返回实体之间的证据路径以及每条关系的原始切片。 */
    @GetMapping("/api/knowledge-bases/insights/graph")
    @RequirePermission({"kb:graph", "document:read"})
    @Operation(summary = "多跳图谱检索", security = @SecurityRequirement(name = "bearerAuth"))
    public ApiResult<Graph> graph(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "问题或实体名称，留空探索高频实体") @RequestParam(name = "question", defaultValue = "") String question,
            @Parameter(description = "最大跳数，1 到 3") @RequestParam(name = "hops", defaultValue = "2") int hops,
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页 1 到 100 条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(insights.graph(SessionContext.requireAccountId(), knowledgeBaseId, question, hops,
                new PageQuery(page, size)), "查询成功");
    }

    /** 查看全库覆盖指标和有效切片中有证据的质量线索。 */
    @GetMapping("/api/knowledge-bases/insights/health")
    @RequirePermission({"kb:health", "document:read"})
    @Operation(summary = "知识库健康度与证据核对", security = @SecurityRequirement(name = "bearerAuth"))
    public ApiResult<Health> health(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "all 全部、duplicate 正文去重、conflict 潜在冲突") @RequestParam(name = "kind", defaultValue = "all") String kind,
            @Parameter(description = "页码，从 1 开始") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页 1 到 100 条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(insights.health(SessionContext.requireAccountId(), knowledgeBaseId, kind,
                new PageQuery(page, size)), "查询成功");
    }

    /** 仅在两侧版本及重复证据仍匹配时解除指定引用，保留原文件。 */
    @PostMapping("/api/knowledge-bases/insights/deduplicate")
    @RequirePermission({"kb:health", "document:read", "document:delete"})
    @Operation(summary = "核对并解除重复引用", security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "409", description = "证据或版本发生变动，需要重新诊断")
    public ApiResult<Void> deduplicate(@RequestBody Deduplicate input) {
        insights.deduplicate(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "已解除重复引用，原文件已保留");
    }
}
