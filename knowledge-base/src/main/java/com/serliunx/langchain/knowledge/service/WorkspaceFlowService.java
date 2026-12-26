package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.WorkspaceFlow.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;

/**
 * 定义任务与知识维护操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface WorkspaceFlowService {
    /** 筛选后台任务。 */
    PageResult<Item> tasks(UUID owner, PageQuery page, UUID knowledgeBaseId, String kind, String state, String name);

    /** 控制后台任务。 */
    void change(UUID owner, Change body);

    /** 查看通知。 */
    PageResult<Notice> notices(UUID owner, PageQuery page, Boolean unread);

    /** 标记通知已读。 */
    void mark(UUID owner, Receipt body);

    /** 查看文档自定义属性与有效期。 */
    Metadata metadata(UUID owner, UUID knowledgeBaseId, UUID documentId);

    /** 修改文档自定义属性与有效期。 */
    Metadata update(UUID owner, Metadata body);

    /** 读取可编辑原文。 */
    Text text(UUID owner, UUID fileId);

    /** 保存文本为新文件版本。 */
    Text save(UUID owner, Text body);
}
