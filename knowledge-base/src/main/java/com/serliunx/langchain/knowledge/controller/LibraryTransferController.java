package com.serliunx.langchain.knowledge.controller;

import com.serliunx.langchain.framework.permission.RequirePermission;
import com.serliunx.langchain.framework.common.web.ApiResult;
import com.serliunx.langchain.knowledge.dto.LibraryVersions.Restored;
import com.serliunx.langchain.knowledge.service.LibraryVersionService;
import com.serliunx.langchain.framework.security.session.SessionContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.UUID;
import org.springframework.web.multipart.MultipartFile;

/**
 * 以 ZIP 迁移知识库原件、配置和切片，不包含应用凭证或授权。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Tag(name="知识库迁移")
@RestController
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/library-versions")
@RequiredArgsConstructor
public class LibraryTransferController {
    private final LibraryVersionService versions;

    /** 下载自有知识库的原件、配置、属性和已发布索引。 */
    @GetMapping(value="/export",produces="application/zip")
    @Operation(summary="导出知识库迁移包",description="当前库存在未发布、归档或索引与原件版本不一致的文档时不能直接导出。")
    @RequirePermission({"kb:transfer","document:download","document:read","chunk:read"})
    public void download(@Parameter(description="知识库标识") @RequestParam("knowledgeBaseId") UUID knowledgeBaseId,
                         @Parameter(description="快照标识，默认导出当前内容") @RequestParam(name="versionId",required=false) UUID versionId,
                         HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader("Cache-Control","no-store");
        response.setHeader("Content-Disposition","attachment; filename=jarvis-"+knowledgeBaseId+".zip");
        versions.exportPackage(SessionContext.requireAccountId(),knowledgeBaseId,versionId,response.getOutputStream());
    }

    /** 导入迁移包，创建仅自己可见的知识库。 */
    @PostMapping(value="/import",consumes="multipart/form-data")
    @Operation(summary="从 ZIP 文件导入知识库",description="支持 v2 与 v1 迁移包，无法核验索引版本的自动切片将从原件重建。")
    @RequirePermission({"kb:transfer","kb:create","kb:strategy","document:upload","chunk:edit"})
    public ApiResult<Restored> upload(@Parameter(description="新库名称") @RequestParam("name") String name,
                                      @RequestPart("file") MultipartFile file) throws IOException {
        try (var input=file.getInputStream()) {
            return ApiResult.success(versions.importPackage(SessionContext.requireAccountId(), name, input), "知识库已导入");
        }
    }
}
