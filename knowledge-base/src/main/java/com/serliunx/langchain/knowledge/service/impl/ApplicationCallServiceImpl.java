package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationCall;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.mapper.ApplicationMapper;
import com.serliunx.langchain.knowledge.service.ApplicationCallService;
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 以数据库原子更新限制多实例调用量，仅保留近 32 天的脱敏请求摘要。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class ApplicationCallServiceImpl implements ApplicationCallService {

    private final ApplicationMapper applications;
    private final JdbcTemplate db;
    private final ResourceUsageService usage;
    private final tools.jackson.databind.ObjectMapper json;

    ApplicationCallServiceImpl(ApplicationMapper applications, JdbcTemplate db, ResourceUsageService usage, tools.jackson.databind.ObjectMapper json) {
        this.json = json;
        this.applications = applications;
        this.db = db;
        this.usage = usage;
    }

    /** 应用自身和账号共享的额度同时生效，任一窗口拒绝均不消耗其他额度。 */
    @Override
    @Transactional
    public boolean accept(ApplicationPrincipal principal) {
        if ((principal.requestsPerMinute() > 0 || principal.dailyQuota() > 0)
                && !Boolean.TRUE.equals(applications.takeQuota(principal.appId(),
                principal.requestsPerMinute(), principal.dailyQuota()))) {
            return false;
        }
        if (usage.openCall(principal.ownerAccountId())) return true;
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return false;
    }

    /** 记录已认证请求，不包含请求正文、查询串或认证头。 */
    @Override
    public void record(ApplicationPrincipal principal, String operation, int status, long elapsedMs) {
        var invocation = principal.invocation();
        db.update("""
                INSERT INTO knowledge_application_call
                  (id,credential_id,request_ids,stages,owner_account_id,application_id,knowledge_base_ids,
                   operation,http_status,success,elapsed_ms)
                VALUES (?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)
                """, invocation.getRequestId(),invocation.getKeyId(),invocation.getSearchIds().toArray(UUID[]::new),
                json.writeValueAsString(invocation.getStages()),principal.ownerAccountId(), principal.appId(), invocation.getKnowledgeBaseIds().toArray(UUID[]::new),
                invocation.getTool() == null ? operation : "MCP " + invocation.getTool(),
                status, status < 400 && !invocation.isFailed(), elapsedMs);
    }

    /** 在一致快照中分页返回账号所属的开放接口调用摘要。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<ApplicationCall> calls(UUID owner, UUID appId, UUID knowledgeBaseId, PageQuery page) {
        String filter = " WHERE c.owner_account_id = ?";
        List<Object> args = new ArrayList<>();
        args.add(owner);
        if (appId != null) {
            filter += " AND c.application_id = ?";
            args.add(appId);
        }
        if (knowledgeBaseId != null) {
            filter += " AND c.knowledge_base_ids @> ARRAY[?]::uuid[]";
            args.add(knowledgeBaseId);
        }
        Long total = db.queryForObject("SELECT COUNT(*) FROM knowledge_application_call c" + filter,
                Long.class, args.toArray());
        args.add(page.size());
        args.add((page.page() - 1L) * page.size());
        var rows = db.query("""
                SELECT c.*, a.name FROM knowledge_application_call c
                LEFT JOIN knowledge_application a ON a.id = c.application_id AND a.owner_account_id = c.owner_account_id
                """ + filter + " ORDER BY c.created_at DESC, c.id DESC LIMIT ? OFFSET ?", (rs, _) ->
                new ApplicationCall(rs.getObject("id", UUID.class), rs.getObject("application_id", UUID.class),
                        rs.getString("name"), List.of((UUID[]) rs.getArray("knowledge_base_ids").getArray()),
                        rs.getString("operation"), rs.getInt("http_status"), rs.getBoolean("success"),
                        rs.getLong("elapsed_ms"), rs.getObject("created_at", OffsetDateTime.class)), args.toArray());
        return new PageResult<>(rows, page.page(), page.size(), total);
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    void purge() {
        db.update("DELETE FROM knowledge_application_call WHERE created_at < now() - interval '32 days'");
        db.update("""
                DELETE FROM knowledge_application_delivery
                WHERE next_attempt_at IS NULL AND last_attempt_at < now() - interval '7 days'
                """);
    }
}
