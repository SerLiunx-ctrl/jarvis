package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.service.LibrarySharingService;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 提供知识发布与分享的协作平台接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/collaboration")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "知识发布与分享")
public class LibrarySharingController {
    private final LibrarySharingService service;

    /** 设置知识库在广场的可见范围。 */
    @RequirePermission({"collaboration:use", "collaboration:publish"})
    @Operation(summary = "设置知识库在广场的可见范围")
    @PutMapping("/publication")
    public ApiResult<Void> publish(
            @RequestBody Publication input) {
        service.publish(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 查询知识广场与我的收藏订阅。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询知识广场与我的收藏订阅")
    @GetMapping("/catalog")
    public ApiResult<PageResult<Card>> catalog(
            @Parameter(description = "名称关键字") @RequestParam(name = "name", required = false) String name,
            @Parameter(description = "ALL、FAVORITE、SUBSCRIBED或UNREAD") @RequestParam(name = "filter", required = false) String filter,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.catalog(SessionContext.requireAccountId(), name, filter, new PageQuery(page, size)), "查询成功");
    }

    /** 修改收藏订阅或标记已读。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "修改收藏订阅或标记已读")
    @PutMapping("/follow")
    public ApiResult<Void> follow(
            @RequestBody Follow input) {
        service.follow(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }

    /** 签发只读分享链接。 */
    @RequirePermission({"collaboration:use", "collaboration:publish"})
    @Operation(summary = "签发只读分享链接")
    @PostMapping("/links")
    public ApiResult<Key> issue(
            @RequestBody LinkInput input,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResult.success(service.issue(SessionContext.requireAccountId(), input), "操作成功");
    }

    /** 查询本人知识库的分享情况。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "查询本人知识库的分享情况")
    @GetMapping("/links")
    public ApiResult<PageResult<Link>> links(
            @Parameter(description = "知识库标识") @RequestParam(name = "knowledgeBaseId") UUID knowledgeBaseId,
            @Parameter(description = "页码") @RequestParam(name = "page", defaultValue = "1") int page,
            @Parameter(description = "每页1至100条") @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResult.success(service.links(SessionContext.requireAccountId(), knowledgeBaseId, new PageQuery(page, size)), "查询成功");
    }

    /** 撤销链接及全部阅读凭据。 */
    @RequirePermission({"collaboration:use"})
    @Operation(summary = "撤销链接及全部阅读凭据")
    @DeleteMapping("/links")
    public ApiResult<Void> revokeLink(
            @Parameter(description = "链接标识") @RequestParam(name = "linkId") UUID linkId) {
        service.revokeLink(SessionContext.requireAccountId(), linkId);
        return ApiResult.success(null, "操作成功");
    }
}
