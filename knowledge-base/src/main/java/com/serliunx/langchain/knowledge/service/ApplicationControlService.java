package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.ApplicationControls.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;

import java.util.UUID;

/**
 * 提供账号内应用访问约束、附加密钥、调用追踪和投递管理。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface ApplicationControlService {
    /** 读取来源、逐库文档范围和应用级检索策略。 */
    Settings settings(UUID owner, UUID app);
    /** 在应用写锁下整体替换安全约束。 */
    Settings save(UUID owner, Settings settings);
    /** 分页读取附加密钥的用途和有效期。 */
    PageResult<Key> keys(UUID owner, UUID app, PageQuery page);
    /** 生成独立的附加密钥，明文仅返回一次。 */
    Issued issue(UUID owner, Issue issue);
    /** 仅撤销指定的附加密钥。 */
    void revoke(UUID owner, UUID app, UUID key);
    /** 通过 HTTP 或检索标识关联调用及阶段。 */
    Trace trace(UUID owner, UUID app, UUID requestId);
    /** 查询当前应用的回调记录。 */
    PageResult<Delivery> deliveries(UUID owner, UUID app, Boolean delivered, PageQuery page);
    /** 重排最近一次尝试失败且未在投递中的事件。 */
    void retry(UUID owner, Retry retry);
}
