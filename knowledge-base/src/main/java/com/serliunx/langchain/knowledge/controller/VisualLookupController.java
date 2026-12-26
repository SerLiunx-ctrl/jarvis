package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.service.VisualLookupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.serliunx.langchain.knowledge.dto.VisualLookupResult;
import java.io.IOException;
import java.util.UUID;

/**
 * 向平台用户提供基于图像描述与文字的语义图片检索。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name="bearerAuth")
@Tag(name="图片语义检索")
public class VisualLookupController {
    private final VisualLookupService service;

    /** 使用本地空间颜色向量按外观检索一张样图。 */
    @Operation(summary="按图片外观查找相似图片",description="使用独立的 384 维空间颜色向量，不调用图像模型或保存样图")
    @RequirePermission({"kb:search","document:upload"})
    @PostMapping(path="/api/knowledge-bases/search/image/appearance",consumes="multipart/form-data")
    public ApiResult<VisualLookupResult> appearance(
            @Parameter(description="目标知识库") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="查询样图，JPEG 或 PNG，最大 12 MiB") @RequestPart("file") MultipartFile file,
            @Parameter(description="检索条数，1 至 20，默认 5") @RequestParam(name="topK",required=false) Integer topK) throws IOException {
        try(var sample=file.getInputStream()) {
            return ApiResult.success(service.appearance(SessionContext.requireAccountId(),library,sample,topK),"外观检索成功");
        }
    }

    /** 使用单张 JPEG 或 PNG 查找库中已索引的图片。 */
    @Operation(summary="以图搜图",description="按库内图像识别与检索配置匹配样图和图文内容，不保存原始样图，识别文本参与检索统计")
    @RequirePermission({"kb:search","document:ocr","document:upload"})
    @PostMapping(path="/api/knowledge-bases/search/image",consumes="multipart/form-data")
    public ApiResult<KnowledgeSearchResponse> search(
            @Parameter(description="目标知识库") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="样图，JPEG 或 PNG，最大 12 MiB") @RequestPart("file") MultipartFile file,
            @Parameter(description="检索条数，1 至 20") @RequestParam(name="topK",required=false) Integer topK) throws IOException {
        try(var sample=file.getInputStream()) {
            return ApiResult.success(service.search(SessionContext.requireAccountId(),library,sample,topK),"图片检索成功");
        }
    }
}
