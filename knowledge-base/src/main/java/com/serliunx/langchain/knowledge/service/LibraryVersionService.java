package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.LibraryVersions.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;

/**
 * 定义知识库快照与发布操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface LibraryVersionService {
    /** 导出当前内容或指定快照，调用方负责关闭输出流。 */
    void exportPackage(UUID owner, UUID knowledgeBaseId, UUID versionId, java.io.OutputStream output);

    /** 校验版本包后以独立私有库导入。 */
    Restored importPackage(UUID owner, String name, java.io.InputStream input);

    /** 分页查看快照。 */
    PageResult<Snapshot> list(UUID owner, PageQuery page, UUID knowledgeBaseId);

    /** 保存当前原件、设置和索引快照。 */
    Snapshot create(UUID owner, Create body);

    /** 对比目标版本与当前知识库。 */
    Diff diff(UUID owner, UUID knowledgeBaseId, UUID versionId);

    /** 回滚或发布快照到当前库。 */
    Restored apply(UUID owner, Apply body);

    /** 删除未发布版本。 */
    void remove(UUID owner, UUID knowledgeBaseId, UUID versionId);
}
