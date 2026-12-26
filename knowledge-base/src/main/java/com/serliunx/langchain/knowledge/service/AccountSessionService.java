package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.AccountSession;

import java.util.UUID;

/**
 * 查询与撤销指定账号的登录会话。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface AccountSessionService {

    /** 分页查询活动会话并标记请求使用的会话。 */
    PageResult<AccountSession> list(UUID accountId, UUID currentSessionId, PageQuery query);

    /** 撤销目标账号的指定会话。 */
    void revoke(UUID accountId, UUID sessionId);

    /** 撤销目标账号当前所有会话，包括发起本次请求的本人会话。 */
    void revokeAll(UUID accountId);
}
