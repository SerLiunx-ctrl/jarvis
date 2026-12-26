package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.ApplicationControls.*;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/**
 * 定义开放接口批量导入、游标同步和健康检查操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface OpenLibraryService {
    /** 将批次内文件一次性提交到现有异步索引队列。 */
    Batch submit(ApplicationPrincipal app, UUID library, List<MultipartFile> files, Integer chunkSize, Integer overlap);
    /** 查询本应用上传的一批文档，沿用单文档进度。 */
    Batch progress(ApplicationPrincipal app, UUID library, UUID importId);
    /** 分段读取可见文档的有序变更，省略游标时从当前时刻开始。 */
    Feed changes(ApplicationPrincipal app, UUID library, Long cursor, int size);
    /** 检查存储和索引状态，可选主动调用已配置模型。 */
    Health health(ApplicationPrincipal app, UUID library, boolean probe);
}
