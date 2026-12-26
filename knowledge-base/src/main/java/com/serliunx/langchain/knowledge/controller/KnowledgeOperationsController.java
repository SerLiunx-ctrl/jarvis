package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.knowledge.dto.KnowledgeOperations.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.KnowledgeOperationsService;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.framework.permission.RequirePermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 知识库运行与存储检查的平台入口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="知识库运行与存储检查")
@SecurityRequirement(name="bearerAuth")
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class KnowledgeOperationsController {
    private final KnowledgeOperationsService service;

    /** 查询向量索引、缓存与集群运行指标。 */
    @Operation(summary="查询向量索引、缓存与集群运行指标")
    @GetMapping("/admin/knowledge/status")
    @RequirePermission({"system:admin"})
    public ApiResult<Stats> stats() {
        return ApiResult.success(service.stats(SessionContext.requireAccountId()), "操作成功");
    }

    /** 核查本账号当前及历史原件与孤立对象。 */
    @Operation(summary="核查本账号当前及历史原件与孤立对象")
    @PostMapping("/workspace/storage/scan")
    @RequirePermission({"kb:storage","document:read"})
    public ApiResult<Scan> scan() {
        return ApiResult.success(service.scan(SessionContext.requireAccountId()), "操作成功");
    }

    /** 查询本账号存储差异。 */
    @Operation(summary="查询本账号存储差异")
    @GetMapping("/workspace/storage/issues")
    @RequirePermission({"kb:storage","document:read"})
    public ApiResult<PageResult<Issue>> issues(@Parameter(description="差异类型") @RequestParam(name="issue",required=false) String issue,
            @Parameter(description="页码，从 1 开始") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数，上限 100") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.issues(SessionContext.requireAccountId(), issue, new PageQuery(page,size)), "操作成功");
    }

    /** 重新验证并清理本账号的孤立对象。 */
    @Operation(summary="重新验证并清理本账号的孤立对象")
    @PostMapping("/workspace/storage/clean")
    @RequirePermission({"kb:storage","document:delete"})
    public ApiResult<Void> clean(@RequestBody Clean input) {
        service.clean(SessionContext.requireAccountId(), input);
        return ApiResult.success(null, "操作成功");
    }
    /** 以 Prometheus 文本协议输出不含业务标识的指标。 */
    @GetMapping(value="/admin/knowledge/prometheus", produces="text/plain")
    @RequirePermission("system:admin")
    @Operation(summary="导出知识库集群 Prometheus 指标")
    public void prometheus(jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        var stats=service.stats(SessionContext.requireAccountId());
        response.setContentType("text/plain; version=0.0.4; charset=UTF-8");
        response.setHeader("Cache-Control","no-store");
        var output=response.getWriter();
        if (stats.vectorRate()!=null) output.println("jarvis_kb_embedding_rate "+stats.vectorRate());
        output.println("jarvis_kb_pending "+stats.queued());
        output.println("jarvis_kb_running "+stats.running());
        output.println("jarvis_kb_expired_leases "+stats.expired());
        output.println("jarvis_kb_chunks_per_second "+stats.chunksPerSecond());
        output.println("jarvis_kb_chunk_bytes "+stats.bytes());
        output.println("jarvis_kb_cache_available "+(stats.cache().available()?1:0));
        output.println("jarvis_kb_cache_sample_bytes "+stats.cache().bytes());
        output.println("jarvis_kb_invalid_indexes "+stats.indexes().stream().filter(i->!i.valid()).count());
    }
}
