package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.security.session.SessionService;
import com.serliunx.langchain.knowledge.dto.AccountSession;
import com.serliunx.langchain.knowledge.service.AccountSessionService;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * 通过账号独立的 Redis 会话索引分页查询、逐条或整体清退登录。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class AccountSessionServiceImpl implements AccountSessionService {

    private final SessionService sessions;

    AccountSessionServiceImpl(SessionService sessions) {
        this.sessions = sessions;
    }

    /** 查询目标账号的有效会话并返回分页信息。 */
    @Override
    public PageResult<AccountSession> list(UUID accountId, UUID currentSessionId, PageQuery query) {
        var page = sessions.list(accountId, (query.page() - 1L) * query.size(), query.size());
        var records = page.records().stream().map(session -> new AccountSession(session.sessionId(),
                session.sessionId().equals(currentSessionId), session.issuedAt(), session.expiresAt())).toList();
        return new PageResult<>(records, query.page(), query.size(), page.total());
    }

    /** 仅撤销属于目标账号的会话，重复操作幂等。 */
    @Override
    public void revoke(UUID accountId, UUID sessionId) {
        sessions.revoke(accountId, sessionId);
    }

    /** 一次撤销目标账号的全部活动会话。 */
    @Override
    public void revokeAll(UUID accountId) {
        sessions.revokeAll(accountId);
    }
}
