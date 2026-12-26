package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.ApplicationWebhook;
import com.serliunx.langchain.knowledge.dto.ApplicationWebhook.Event;
import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.service.ApplicationWebhookService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 维护每个应用的事件订阅，替换订阅时废弃原密钥和所有在途记录。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class ApplicationWebhookServiceImpl implements ApplicationWebhookService {

    private final JdbcTemplate db;
    private final ApplicationWebhookSender sender;

    ApplicationWebhookServiceImpl(JdbcTemplate db, ApplicationWebhookSender sender) {
        this.db = db;
        this.sender = sender;
    }

    /** 仅返回当前账号应用的回调配置和投递统计。 */
    @Override
    public ApplicationWebhook.Settings settings(UUID ownerAccountId, UUID appId) {
        var records = db.query("""
                SELECT h.url, h.events, count(*) FILTER (WHERE d.next_attempt_at IS NOT NULL) pending,
                       count(*) FILTER (WHERE d.delivered AND d.last_attempt_at >= now() - interval '7 days') delivered,
                       count(*) FILTER (WHERE NOT d.delivered AND d.next_attempt_at IS NULL
                            AND d.last_attempt_at >= now() - interval '7 days') failed,
                       max(d.last_attempt_at) last_attempt_at
                FROM knowledge_application a LEFT JOIN knowledge_application_webhook h ON a.id = h.application_id
                LEFT JOIN knowledge_application_delivery d ON d.subscription_id = h.id
                WHERE a.owner_account_id = ? AND a.id = ? GROUP BY h.id
                """, (rs, _) -> new ApplicationWebhook.Settings(rs.getString("url"),
                rs.getArray("events") == null ? Set.of() : Arrays.stream((String[]) rs.getArray("events").getArray())
                        .map(Event::valueOf).collect(Collectors.toSet()), rs.getLong("pending"), rs.getLong("delivered"),
                rs.getLong("failed"), rs.getObject("last_attempt_at", OffsetDateTime.class)), ownerAccountId, appId);
        if (records.isEmpty()) {
            throw missing();
        }
        return records.getFirst();
    }

    /** 原子替换当前账号名下的订阅，重新签发仅显示一次的签名密钥。 */
    @Override
    @Transactional
    public ApplicationWebhook.Created subscribe(UUID ownerAccountId, ApplicationWebhook.Request request) {
        if (request.appId() == null || request.events() == null || request.events().isEmpty()
                || request.events().stream().anyMatch(Objects::isNull)) {
            throw new KnowledgeApiException(HttpStatus.BAD_REQUEST, ApplicationApiCode.INVALID_APPLICATION,
                    "请选择应用和至少一项事件");
        }
        sender.validate(request.url());
        unsubscribe(ownerAccountId, request.appId());
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO knowledge_application_webhook(id, application_id, url, events)
                VALUES (?, ?, ?, ?::text[])
                """, id, request.appId(), request.url(), request.events().stream().map(Event::name).toArray(String[]::new));
        return new ApplicationWebhook.Created(sender.secret(id));
    }

    /** 锁定应用后撤销当前订阅并级联删除待投递事件。 */
    @Override
    @Transactional
    public void unsubscribe(UUID ownerAccountId, UUID appId) {
        if (db.queryForList("SELECT id FROM knowledge_application WHERE owner_account_id = ? AND id = ? FOR UPDATE",
                UUID.class, ownerAccountId, appId).isEmpty()) {
            throw missing();
        }
        db.update("DELETE FROM knowledge_application_webhook WHERE application_id = ?", appId);
    }

    /** 与整库索引原子切换共同提交重建完成事件。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void rebuilt(UUID knowledgeBaseId) {
        db.queryForObject("SELECT enqueue_application_event(?, NULL, 'REBUILD_COMPLETED')", Object.class, knowledgeBaseId);
    }

    private static KnowledgeApiException missing() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, ApplicationApiCode.APPLICATION_NOT_FOUND, "应用不存在");
    }
}
