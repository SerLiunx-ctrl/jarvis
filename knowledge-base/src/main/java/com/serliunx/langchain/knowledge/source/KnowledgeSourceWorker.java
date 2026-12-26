package com.serliunx.langchain.knowledge.source;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.service.ResourceQuotaCode;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource.Type;
import com.serliunx.langchain.knowledge.entity.KnowledgeSourceEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSourceMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.KnowledgeFileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 短事务领取任务，在事务外读取远端文件，再在有效租约内原子保存版本、引用和结果。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Slf4j
@Component
class KnowledgeSourceWorker {
    private final TransactionTemplate transactions;
    private final KnowledgeSourceMapper sources;
    private final SourceConnections connections;
    private final SourceReader reader;
    private final KnowledgeFileService files;
    private final KnowledgeDocumentService documents;
    private final AccessPolicyService access;

    KnowledgeSourceWorker(TransactionTemplate transactions, KnowledgeSourceMapper sources, SourceConnections connections,
                          SourceReader reader, KnowledgeFileService files, KnowledgeDocumentService documents,
                          AccessPolicyService access) {
        this.access = access;
        this.transactions = transactions;
        this.sources = sources;
        this.connections = connections;
        this.reader = reader;
        this.files = files;
        this.documents = documents;
    }

    @Scheduled(fixedDelayString = "${jarvis.knowledge.sources.poll-interval:3s}",
            initialDelayString = "${jarvis.knowledge.sources.poll-interval:3s}")
    void poll() {
        var row = transactions.execute(tx -> claim());
        if (row == null) {
            return;
        }
        try {
            checkSync(row.getOwnerAccountId());
            var type = Type.valueOf(row.getSourceType());
            var target = connections.resolve(row.getOwnerAccountId(), type, row.getLocation(), row.getConnectionName());
            var items = reader.read(type, target);
            transactions.executeWithoutResult(tx -> save(row, items));
        } catch (IOException | RuntimeException error) {
            log.warn("同步数据源 {} 失败，异常类型 {}", row.getId(), error.getClass().getSimpleName());
            var quota = ResourceQuotaCode.detect(error);
            String reason = quota != null && quota.apiCode() instanceof ResourceQuotaCode ? quota.getReason() : switch (error) {
                case SourceFailure expected -> expected.getMessage();
                case IOException ignored -> "无法连接数据源，请检查网络、HTTPS 证书及公开地址";
                case ApiException ignored -> "连接授权失效、文件格式不符或目标知识库不可用";
                default -> "同步失败，请检查来源设置和文件内容后重试";
            };
            transactions.executeWithoutResult(tx -> finish(row, "FAILED", reason));
        }
    }

    private KnowledgeSourceEntity claim() {
        var row = sources.lockDue();
        if (row != null) {
            row.setClaimId(UUID.randomUUID());
            sources.update(Wrappers.<KnowledgeSourceEntity>lambdaUpdate()
                    .eq(KnowledgeSourceEntity::getOwnerAccountId, row.getOwnerAccountId())
                    .eq(KnowledgeSourceEntity::getId, row.getId())
                    .set(KnowledgeSourceEntity::getClaimId, row.getClaimId())
                    .set(KnowledgeSourceEntity::getStatus, "RUNNING")
                    .setSql("lease_until = now() + interval '10 minutes'"));
        }
        return row;
    }

    private void checkSync(UUID owner) {
        if (!access.allowed(owner, "source:manage") || !access.allowed(owner, "document:upload")) {
            throw new SourceFailure("账号已停用或缺少数据源管理、文件上传权限");
        }
    }

    private void save(KnowledgeSourceEntity row, List<SourceReader.Item> items) {
        UUID owner = row.getOwnerAccountId();
        checkSync(owner);
        UUID library = row.getKnowledgeBaseId();
        if (sources.selectOne(Wrappers.<KnowledgeSourceEntity>lambdaQuery()
                .eq(KnowledgeSourceEntity::getId, row.getId()).eq(KnowledgeSourceEntity::getOwnerAccountId, owner)
                .eq(KnowledgeSourceEntity::getClaimId, row.getClaimId()).apply("lease_until > clock_timestamp()")
                .last("FOR UPDATE")) == null) {
            return;
        }
        int created = 0;
        int changed = 0;
        int linked = 0;
        for (var item : items) {
            String key = digest((row.getSourceType() + "\n" + row.getConnectionName() + "\n" + row.getLocation()
                    + "\n" + item.path()).getBytes(UTF_8));
            UUID id = sources.lockFile(owner, key);
            KnowledgeFileResponse file;
            var data = new ByteArrayInputStream(item.bytes());
            if (id == null) {
                file = files.upload(owner, item.fileName(), item.bytes().length, data);
                sources.mapFile(owner, key, file.id());
                created++;
            } else {
                file = files.find(owner, id);
                if (!digest(item.bytes()).equals(file.sha256())) {
                    if (!access.allowed(owner, "document:update")) {
                        throw new SourceFailure("缺少文件更新权限，本次同步已取消");
                    }
                    file = files.replace(owner, id, item.fileName(), item.bytes().length, data);
                    changed++;
                }
            }
            if (library != null && file.references().stream().noneMatch(ref -> library.equals(ref.knowledgeBaseId()))) {
                documents.link(owner, library, file.id(), null, null);
                linked++;
            }
        }
        String summary = "读取 %d 份，新增 %d 份，更新 %d 份，未变化 %d 份，新增引用 %d 个"
                .formatted(items.size(), created, changed, items.size() - created - changed, linked);
        if (!finish(row, "SUCCESS", summary)) {
            throw new SourceFailure("同步租约已失效");
        }
    }

    private boolean finish(KnowledgeSourceEntity row, String status, String message) {
        return sources.update(Wrappers.<KnowledgeSourceEntity>lambdaUpdate()
                .eq(KnowledgeSourceEntity::getOwnerAccountId, row.getOwnerAccountId())
                .eq(KnowledgeSourceEntity::getId, row.getId())
                .eq(KnowledgeSourceEntity::getClaimId, row.getClaimId()).apply("lease_until > clock_timestamp()")
                .set(KnowledgeSourceEntity::getStatus, status).set(KnowledgeSourceEntity::getMessage, message)
                .setSql("claim_id = NULL, lease_until = NULL, finished_at = clock_timestamp(), "
                        + "next_run_at = CASE WHEN interval_minutes > 0 "
                        + "THEN clock_timestamp() + make_interval(mins => interval_minutes) END")) == 1;
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("文件摘要算法不可用", exception);
        }
    }
}
