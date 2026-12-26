package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.LibraryCare.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;

/**
 * 文档发布与个人工作区的业务契约。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface LibraryCareService {
    /** 查询资料发布策略。 */
    Publication config(UUID owner, UUID knowledgeBaseId);

    /** 配置新版本的审核要求。 */
    void configure(UUID owner, Publication input);

    /** 查询文档审核队列。 */
    PageResult<Review> reviews(UUID owner, UUID knowledgeBaseId, String state, String q, PageQuery page);

    /** 提交审核、发布或归档。 */
    void decide(UUID owner, Decision input);

    /** 设置索引任务优先级。 */
    void priority(UUID owner, Priority input);

    /** 获取个人工作区配置。 */
    Preferences preferences(UUID owner);

    /** 保存个人工作区配置。 */
    void save(UUID owner, Preferences input);

    /** 在当前账号获准的资源中查找。 */
    PageResult<Found> find(UUID owner, String q, String kind, PageQuery page);

    /** 查询本人的回收站。 */
    PageResult<BinItem> list(UUID owner, String kind, String q, PageQuery page);

    /** 批量移入回收站。 */
    void move(UUID owner, Move input);

    /** 批量恢复或永久清除。 */
    void resolve(UUID owner, Resolve input);

    /** 在当前账号和文档范围内读取指定历史版本的原件。 */
    Original original(UUID owner, UUID knowledgeBaseId, UUID documentId, int version);
}
