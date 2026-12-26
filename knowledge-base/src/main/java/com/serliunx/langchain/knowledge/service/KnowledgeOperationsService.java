package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.KnowledgeOperations.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;

/**
 * 知识库运行与存储检查的业务契约。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface KnowledgeOperationsService {
    /** 查询向量索引、缓存与集群运行指标。 */
    Stats stats(UUID owner);

    /** 核查本账号当前及历史原件与孤立对象。 */
    Scan scan(UUID owner);

    /** 查询本账号存储差异。 */
    PageResult<Issue> issues(UUID owner, String issue, PageQuery page);

    /** 重新验证并清理本账号的孤立对象。 */
    void clean(UUID owner, Clean input);
}
