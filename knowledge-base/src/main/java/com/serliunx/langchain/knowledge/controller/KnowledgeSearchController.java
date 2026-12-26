package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMetricsResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchMetricsService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 提供当前登录账号的文档检索和工作台指标查询接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@RestController
@RequestMapping(path = "/api/knowledge-bases/search", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "知识库检索")
@SecurityRequirement(name = BEARER_AUTH)
public class KnowledgeSearchController {

    private final KnowledgeSearchService knowledgeSearchService;
    private final KnowledgeSearchMetricsService metricsService;

    KnowledgeSearchController(KnowledgeSearchService knowledgeSearchService, KnowledgeSearchMetricsService metricsService) {
        this.knowledgeSearchService = knowledgeSearchService;
        this.metricsService = metricsService;
    }

    /**
     * 在当前账号所属知识库中通过标题、正文关键词和向量召回切片，返回重排去重后的结果及其来源。
     *
     * @param request 包含知识库标识、问题和可选结果数的请求
     * @return 包含匹配切片及其来源的检索响应
     * @throws ApiException 请求无效、知识库不可访问、索引不兼容或向量服务不可用时抛出
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "检索知识库",
            description = "对 knowledgeBaseIds 中的知识库融合标题、正文关键词和向量召回，合并后返回全局 TopK。兼容原有 knowledgeBaseId。"
                    + "候选按相关性重排并去除同章节的重复切片。"
                    + "完整标题命中优先，最多返回 topK 条。每条结果包含切片内容、余弦相似度和来源。"
                    + "缓存启用时，相同知识库版本、问题和 topK 在有效期内复用结果。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = KnowledgeSearchRequest.class),
                    examples = @ExampleObject(name = "检索请求", value = """
                            {
                              "knowledgeBaseIds": ["7cc5ef53-9881-4bbc-90c0-d992846c518b"],
                              "question": "如何配置核显直通，使用 vfio-pci 还是 i915？",
                              "topK": 5
                            }
                            """))))
    @ApiResponse(responseCode = "200", description = "重排去重后的检索结果，包含余弦相似度和来源文档", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "知识库标识、问题或返回结果数无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)),
            headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "Bearer 认证响应头",
                    schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "409", description = "当前向量模型配置与既有索引不匹配", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "503", description = "向量服务或登录会话服务暂不可用", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeSearchResponse> search(@RequestBody KnowledgeSearchRequest request) {
        UUID ownerAccountId = SessionContext.requireAccountId();
        return ApiResult.success(knowledgeSearchService.search(ownerAccountId, request.requireKnowledgeBaseIds(), request.question(),
                request.topK(), Source.PLATFORM), "检索成功");
    }

    /**
     * 查询当前账号的检索量、命中率、缓存使用率、召回成功率和耗时趋势。
     *
     * @param range 统计区间，支持 24h、7d 和 30d
     * @param knowledgeBaseId 可选的单库筛选
     * @param multiOnly 是否仅统计多库检索
     * @param source 可选的请求来源
     * @return 工作台统计结果
     * @throws ApiException 筛选无效或知识库不可访问时抛出
     */
    @GetMapping("/metrics")
    @Operation(summary = "查询检索性能指标", description = "仅当前登录账号可查。单库筛选仅计该库的单库检索，多库请求在总览中只计一次。")
    @ApiResponse(responseCode = "200", description = "检索性能指标查询成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "区间或筛选条件无效", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "401", description = "Bearer 访问令牌缺失、无效或已过期", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    @ApiResponse(responseCode = "404", description = "知识库不存在", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApiResult.class)))
    public ApiResult<KnowledgeSearchMetricsResponse> metrics(
            @Parameter(description = "统计区间", schema = @Schema(allowableValues = {"24h", "7d", "30d"}))
            @RequestParam(name = "range", defaultValue = "24h") String range,
            @Parameter(description = "仅统计指定知识库的单库请求")
            @RequestParam(name = "knowledgeBaseId", required = false) UUID knowledgeBaseId,
            @Parameter(description = "仅统计多库请求，与 knowledgeBaseId 互斥")
            @RequestParam(name = "multiOnly", defaultValue = "false") boolean multiOnly,
            @Parameter(description = "来源，PLATFORM 为平台，OPEN_API 为应用开放接口")
            @RequestParam(name = "source", required = false) Source source) {
        return ApiResult.success(metricsService.report(SessionContext.requireAccountId(), range, knowledgeBaseId, multiOnly, source),
                "查询成功");
    }
}
