package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Report;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Run;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchLabService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 向平台账号提供检索评测与轻量图谱查询接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequestMapping(path = "/api/knowledge-bases/search", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = BEARER_AUTH)
@Tag(name = "检索评测与图谱")
@ApiResponse(responseCode = "400", description = "请求参数、分页或评测内容无效",
        content = @Content(schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "401", description = "缺少有效的平台登录会话",
        content = @Content(schema = @Schema(implementation = ApiResult.class)))
@ApiResponse(responseCode = "404", description = "评测集或知识库不存在",
        content = @Content(schema = @Schema(implementation = ApiResult.class)))
public class KnowledgeSearchLabController {

    private final KnowledgeSearchLabService service;

    KnowledgeSearchLabController(KnowledgeSearchLabService service) {
        this.service = service;
    }

    /**
     * 读取账号的评测集。
     *
     * @param page 页码
     * @param size 每页条数
     * @return 评测集及问题
     */
    @RequirePermission("kb:evaluate")
    @GetMapping("/evaluations")
    @Operation(summary = "分页读取评测集")
    @ApiResponse(responseCode = "200", description = "按更新时间倒序的评测集", useReturnTypeSchema = true)
    public ApiResult<PageResult<KnowledgeSearchEvaluation>> list(
            @Parameter(description = "从 1 开始的页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100 条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.list(SessionContext.requireAccountId(), new PageQuery(page, size)), "查询成功");
    }

    /**
     * 创建或替换当前账号的一个评测集。
     *
     * @param input 名称及样本
     * @return 保存后的评测集
     */
    @RequirePermission("kb:evaluate")
    @PostMapping(path = "/evaluations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "创建或更新评测集", description = "带 evaluationId 时替换原评测集，保留历史报告。")
    @ApiResponse(responseCode = "200", description = "已保存评测集", useReturnTypeSchema = true)
    public ApiResult<KnowledgeSearchEvaluation> save(@RequestBody KnowledgeSearchEvaluation input) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(), input), "评测集已保存");
    }

    /**
     * 删除评测集和报告。
     *
     * @param id 评测集标识
     * @return 删除结果
     */
    @RequirePermission("kb:evaluate")
    @DeleteMapping("/evaluations")
    @Operation(summary = "删除评测集及其历史报告")
    @ApiResponse(responseCode = "200", description = "删除成功", useReturnTypeSchema = true)
    public ApiResult<Void> remove(@Parameter(description = "评测集标识") @RequestParam("evaluationId") UUID id) {
        service.delete(SessionContext.requireAccountId(), id);
        return ApiResult.success(null, "评测集已删除");
    }

    /**
     * 执行一次评测。
     *
     * @param run 评测集和方案
     * @return 各方案的分数和逐题结果
     */
    @RequirePermission({"kb:evaluate", "kb:search"})
    @PostMapping(path = "/evaluations/run", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "批量运行并比较检索方案", description = "跳过结果缓存和工作台线上统计，对各方案实测同一组问题。")
    @ApiResponse(responseCode = "200", description = "已完成评测并保存报告", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "存在向量配置不兼容的知识库",
            content = @Content(schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "向量服务暂不可用",
            content = @Content(schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<Report> run(@RequestBody Run run) {
        return ApiResult.success(service.run(SessionContext.requireAccountId(), run), "评测完成");
    }

    /**
     * 分页查询历史评测结果。
     *
     * @param id 评测集标识
     * @param page 页码
     * @param size 每页条数
     * @return 评测报告
     */
    @RequirePermission("kb:evaluate")
    @GetMapping("/evaluations/history")
    @Operation(summary = "分页读取指定评测集的历史报告")
    @ApiResponse(responseCode = "200", description = "按运行时间倒序排列的报告", useReturnTypeSchema = true)
    public ApiResult<PageResult<Report>> history(
            @Parameter(description = "评测集标识") @RequestParam("evaluationId") UUID id,
            @Parameter(description = "从 1 开始的页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，最多 100 条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.history(SessionContext.requireAccountId(), id, new PageQuery(page, size)), "查询成功");
    }

    /**
     * 查询已发布文档中的实体共现。
     *
     * @param id 知识库标识
     * @param term 选填的中心词
     * @return 图谱和证据
     */
    @RequirePermission("kb:graph")
    @GetMapping("/graph")
    @Operation(summary = "查询关键词共现图谱", description = "分析最近发布的最多 500 个匹配切片，返回最多 20 个节点和 60 条共现关系。")
    @ApiResponse(responseCode = "200", description = "词条频次、共现关系和原文证据", useReturnTypeSchema = true)
    public ApiResult<KnowledgeGraphResponse> graph(
            @Parameter(description = "知识库标识") @RequestParam("knowledgeBaseId") UUID id,
            @Parameter(description = "选填的中心词，最多 80 字") @RequestParam(name = "term", required = false) String term) {
        return ApiResult.success(service.graph(SessionContext.requireAccountId(), id, term), "查询成功");
    }
}
