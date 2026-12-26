package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.service.LibrarySharingService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 提供无需登录的广场目录与受控正文阅读。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/public")
@Tag(name = "知识广场与公开阅读")
public class PublicLibrarySharingController {
    private final LibrarySharingService service;

    /** 公开浏览广场知识库。 */
    @Operation(summary = "公开浏览广场知识库")
    @GetMapping("/libraries")
    public ApiResult<PageResult<Card>> explore(
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.explore(name, new PageQuery(page, size)), "查询成功");
    }

    /** 阅读公开内容或通过分享密钥访问。 */
    @Operation(summary = "阅读公开内容或通过分享密钥访问")
    @PostMapping("/library-content")
    public ApiResult<ReadPage> content(
            @RequestBody Read input,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResult.success(service.content(input), "操作成功");
    }
}
