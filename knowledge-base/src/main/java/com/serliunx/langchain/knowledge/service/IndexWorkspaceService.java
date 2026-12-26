package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.IndexWorkspace.*;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;
import java.io.InputStream;

/**
 * 定义账号内切片管理、分片预览与文档批量处理。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface IndexWorkspaceService {
    /** 按账号归属校验后原子执行批量操作。 */
    int batch(UUID owner, Batch request);
    /** 读取含禁用状态与编辑版本的切片。 */
    Editor editor(UUID owner, UUID libraryId, UUID documentId, PageQuery page, String term);
    /** 修改正文、检索开关或向量，失败时保留旧版本。 */
    void edit(UUID owner, Edit request);
    /** 按指定配置预览上传流，显式启用智能配置时会按需调用模型，不保存文件或向量。 */
    PageResult<TextChunk> preview(UUID owner, UUID libraryId, String name, InputStream input, Integer size,
                                  Integer overlap, boolean smart, PageQuery page);
    /** 提交后台整库构建任务。 */
    Job migrate(UUID owner, Migration request);
    /** 分页列出当前账号可见的整库任务。 */
    PageResult<Job> jobs(UUID owner, UUID libraryId, PageQuery page);
}
