package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource;

import java.util.UUID;

/**
 * 管理账号数据源和手动同步任务。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface KnowledgeSourceService {
    /** 返回当前账号可用的公开主机及连接别名。 */
    KnowledgeSource.Options options(UUID owner);

    /** 分页查询账号的数据源，可限定到指定知识库。 */
    PageResult<KnowledgeSource> list(UUID owner, UUID knowledgeBaseId, PageQuery page);

    /** 创建数据源并排队首次同步。 */
    KnowledgeSource create(UUID owner, KnowledgeSource.Create create);

    /** 修改数据源的名称和同步频率，保留已导入的文件。 */
    KnowledgeSource update(UUID owner, KnowledgeSource.Update update);

    /** 提交手动同步任务，已有任务时拒绝重复提交。 */
    KnowledgeSource sync(UUID owner, UUID sourceId);

    /** 移除配置并取消后续写回，保留所有原文件和引用。 */
    void delete(UUID owner, UUID sourceId);
}
