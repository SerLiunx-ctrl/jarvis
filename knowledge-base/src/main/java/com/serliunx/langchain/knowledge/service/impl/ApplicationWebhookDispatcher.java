package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.ApplicationPolicy.Permission;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/**
 * 使用数据库租约领取事件，在独立虚拟线程中投递并按退避间隔重试。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
public class ApplicationWebhookDispatcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApplicationWebhookDispatcher.class);
    private final Semaphore workers = new Semaphore(4);
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ApplicationWebhookSender sender;
    private final AccessPolicyService access;

    ApplicationWebhookDispatcher(JdbcTemplate db, ObjectMapper json, ApplicationWebhookSender sender,
                                 AccessPolicyService access) {
        this.access = access;
        this.db = db;
        this.json = json;
        this.sender = sender;
    }

    /** 从待投递队列领取本轮可并发处理的事件，异步投递。 */
    @Scheduled(fixedDelayString = "${jarvis.webhook.interval:2s}")
    public void poll() {
        if (!sender.enabled()) {
            return;
        }
        while (workers.tryAcquire()) {
            boolean running = false;
            try {
                var claim = UUID.randomUUID();
                var ids = db.queryForList("""
                        UPDATE knowledge_application_delivery SET claim_id = ?,
                            next_attempt_at = now() + interval '2 minutes'
                        WHERE id = (SELECT id FROM knowledge_application_delivery
                                     WHERE next_attempt_at <= now() ORDER BY next_attempt_at, id
                                     LIMIT 1 FOR UPDATE SKIP LOCKED)
                        RETURNING id
                        """, UUID.class, claim);
                if (ids.isEmpty()) {
                    return;
                }
                Thread.startVirtualThread(() -> {
                    try {
                        deliver(ids.getFirst(), claim);
                    } catch (RuntimeException error) {
                        LOGGER.warn("处理应用事件失败，租约到期后重试，事件 {}", ids.getFirst(), error);
                    } finally {
                        workers.release();
                    }
                });
                running = true;
            } finally {
                if (!running) {
                    workers.release();
                }
            }
        }
    }

    private void deliver(UUID id, UUID claim) {
        var jobs = db.query("""
                SELECT d.*, h.url, a.id AS app_id, a.owner_account_id
                  FROM knowledge_application_delivery d
                  JOIN knowledge_application_webhook h ON h.id = d.subscription_id
                  JOIN knowledge_application a ON a.id = h.application_id
                  JOIN knowledge_base kb ON kb.id = d.knowledge_base_id AND kb.owner_account_id = a.owner_account_id
                  JOIN knowledge_application_grant g ON g.application_id = a.id AND g.knowledge_base_id = kb.id
                 WHERE d.id = ? AND d.claim_id = ? AND d.next_attempt_at > now()
                   AND a.enabled AND kb.enabled AND (g.permissions & 2) = 2
                   AND (a.key_expires_at IS NULL OR a.key_expires_at > now())
                   AND (d.document_id IS NULL OR kb_app_visible(a.id,kb.id,d.document_id))
                   AND (d.document_id IS NULL OR EXISTS (SELECT 1 FROM knowledge_document doc
                        WHERE doc.id = d.document_id AND doc.knowledge_base_id = kb.id))
                """, (rs, _) -> new Delivery(rs.getObject("owner_account_id", UUID.class),
                rs.getString("url"), rs.getObject("subscription_id", UUID.class),
                new Payload(id, rs.getString("event"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("app_id", UUID.class), rs.getObject("knowledge_base_id", UUID.class),
                        rs.getObject("document_id", UUID.class))), id, claim);
        if (jobs.isEmpty() || !canDeliver(jobs.getFirst().owner())) {
            db.update("DELETE FROM knowledge_application_delivery WHERE id = ? AND claim_id = ?", id, claim);
            return;
        }

        var job = jobs.getFirst();
        boolean success;
        String error = "接收端未返回成功状态";
        try {
            success = sender.send(job.url(), job.subscriptionId(), json.writeValueAsBytes(job.payload()));
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("投递应用事件 {} 失败，原因 {}", id, exception.getClass().getSimpleName());
            error = exception instanceof java.net.SocketTimeoutException ? "接收端连接超时" : "回调地址校验或连接失败";
            success = false;
        }
        db.update("""
                UPDATE knowledge_application_delivery
                SET attempts = attempts + 1, delivered = ?, error = ?, last_attempt_at = now(), claim_id = NULL,
                    next_attempt_at = CASE WHEN ? OR attempts >= 4 THEN NULL
                        ELSE now() + (ARRAY[10, 60, 300, 1800])[attempts + 1] * interval '1 second' END
                WHERE id = ? AND claim_id = ?
                """, success, success ? null : error, success, id, claim);
    }

    private boolean canDeliver(UUID owner) {
        var permissions = access.permissions(owner);
        return permissions.contains("open:webhook")
                && (ApplicationPermissionScope.from(permissions).mask() & Permission.READ_DOCUMENTS.mask()) != 0;
    }

    private record Delivery(UUID owner, String url, UUID subscriptionId, Payload payload) {
    }

    private record Payload(UUID eventId, String event, OffsetDateTime occurredAt,
                           UUID appId, UUID knowledgeBaseId, UUID documentId) {
    }
}
