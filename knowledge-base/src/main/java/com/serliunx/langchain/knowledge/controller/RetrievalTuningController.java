package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.RetrievalTuning.*;
import com.serliunx.langchain.knowledge.service.RetrievalTuningService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 提供本库检索调优规则、自动评测计划与回归基线的管理入口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/knowledge-bases/search/tuning")
@SecurityRequirement(name="bearerAuth")
@Tag(name="检索调优与自动评测")
public class RetrievalTuningController {
    private final RetrievalTuningService service;

    /** 按主词、别名、问题及类型筛选本人知识库的调优规则。 */
    @GetMapping
    @Operation(summary="分页查询调优规则")
    @RequirePermission("kb:tuning")
    public ApiResult<PageResult<Rule>> list(
            @Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
            @Parameter(description="规则类型") @RequestParam(name="kind",required=false) Kind kind,
            @Parameter(description="关键词") @RequestParam(name="keyword",required=false) String keyword,
            @Parameter(description="页码") @RequestParam(name="page",defaultValue="1") int page,
            @Parameter(description="每页条数") @RequestParam(name="size",defaultValue="20") int size) {
        return ApiResult.success(service.list(SessionContext.requireAccountId(),library,kind,keyword,new PageQuery(page,size)),"查询成功");
    }

    /** 创建或完整替换一条调优规则。 */
    @PostMapping
    @Operation(summary="保存检索调优规则")
    @RequirePermission("kb:tuning")
    public ApiResult<Rule> save(@RequestBody Rule input) {
        return ApiResult.success(service.save(SessionContext.requireAccountId(),input),"调优规则已保存");
    }

    /** 删除规则并清理其缓存影响。 */
    @DeleteMapping
    @Operation(summary="移除检索调优规则")
    @RequirePermission("kb:tuning")
    public ApiResult<Void> delete(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library,
                                  @Parameter(description="规则标识") @RequestParam("ruleId") UUID ruleId) {
        service.delete(SessionContext.requireAccountId(),library,ruleId);
        return ApiResult.success(null,"调优规则已移除");
    }

    /** 读取当前库的监测状态。 */
    @GetMapping("/monitor")
    @Operation(summary="读取回归基线和当前评测结果")
    @RequirePermission({"kb:tuning","kb:evaluate"})
    public ApiResult<Monitor> monitor(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library) {
        return ApiResult.success(service.monitor(SessionContext.requireAccountId(),library),"查询成功");
    }

    /** 开启或修改自动评测。 */
    @PostMapping("/monitor")
    @Operation(summary="绑定评测集，首次成功结果作为基线")
    @RequirePermission({"kb:tuning","kb:evaluate","kb:search"})
    public ApiResult<Void> watch(@RequestBody Schedule request) {
        service.watch(SessionContext.requireAccountId(),request);
        return ApiResult.success(null,"已安排自动评测");
    }

    /** 停止自动评测，保留报告。 */
    @DeleteMapping("/monitor")
    @Operation(summary="停止自动评测")
    @RequirePermission({"kb:tuning","kb:evaluate"})
    public ApiResult<Void> unwatch(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID library) {
        service.unwatch(SessionContext.requireAccountId(),library);
        return ApiResult.success(null,"已停止自动评测");
    }

    @Schema(name="RetrievalAction",description="回归评测操作")
    public record Action(@Schema(description="知识库标识") UUID knowledgeBaseId,
                         @Schema(description="为真将最近成功结果设为基线，默认立即重测") boolean accept) {}

    /** 更新评测基线或立即重测。 */
    @PostMapping("/monitor/run")
    @Operation(summary="重新评测或采用最近报告作为基线")
    @RequirePermission({"kb:tuning","kb:evaluate","kb:search"})
    public ApiResult<Void> trigger(@RequestBody Action action) {
        service.trigger(SessionContext.requireAccountId(),action.knowledgeBaseId(),action.accept());
        return ApiResult.success(null,action.accept()?"基线已更新":"评测已排队");
    }
}
