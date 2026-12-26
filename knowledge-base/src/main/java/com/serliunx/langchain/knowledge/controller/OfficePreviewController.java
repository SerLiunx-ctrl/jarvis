package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery;
import com.serliunx.langchain.knowledge.dto.SpreadsheetResult;
import com.serliunx.langchain.knowledge.dto.WordPreview;
import com.serliunx.langchain.knowledge.service.OfficePreviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.serliunx.langchain.framework.common.openapi.OpenApiConfiguration.BEARER_AUTH;

/**
 * 为平台账号提供 Word 正文预览和 Excel 结构化检索。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@RestController
@RequirePermission("document:read")
@RequestMapping("/api/files/preview")
@Tag(name = "Office 原文预览")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "400", description = "文件格式、大小或筛选条件无效")
@ApiResponse(responseCode = "401", description = "请登录或重新登录")
@ApiResponse(responseCode = "404", description = "文件不存在")
@ApiResponse(responseCode = "503", description = "文件存储或会话暂不可用")
public class OfficePreviewController {
    private final OfficePreviewService preview;

    OfficePreviewController(OfficePreviewService preview) {
        this.preview = preview;
    }

    /**
     * 按文档原始顺序预览 Word 段落和标题。
     *
     * @param fileId 文件标识
     * @param version 原件版本号
     * @return 文字内容块
     */
    @GetMapping("/word")
    @Operation(summary = "获取 Word 或 PowerPoint 正文")
    @ApiResponse(responseCode = "200", description = "Word 或演示文稿标题与正文", useReturnTypeSchema = true)
    public ApiResult<WordPreview> word(@Parameter(description = "账号文件标识") @RequestParam("fileId") UUID fileId,
            @Parameter(description="原件版本，缺省为当前版本") @RequestParam(name="version", required=false) Integer version) {
        return ApiResult.success(preview.word(SessionContext.requireAccountId(), fileId, version), "读取成功");
    }

    /**
     * 读取工作表、筛选行、选择显示列并对全部匹配行求和。
     *
     * @param query 表格查询参数
     * @param version 原件版本号
     * @return 表格页和统计
     */
    @PostMapping("/spreadsheet")
    @Operation(summary = "预览、筛选和统计 Excel 数据", description = "按原表行号定位，仅使用已保存的公式结果。")
    @ApiResponse(responseCode = "200", description = "工作表、分页行和合计", useReturnTypeSchema = true)
    public ApiResult<SpreadsheetResult> spreadsheet(@RequestBody SpreadsheetQuery query,
            @Parameter(description="原件版本，缺省为当前版本") @RequestParam(name="version", required=false) Integer version) {
        return ApiResult.success(preview.spreadsheet(SessionContext.requireAccountId(), query, version), "查询成功");
    }
}
