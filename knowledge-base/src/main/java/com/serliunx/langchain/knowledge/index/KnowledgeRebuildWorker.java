package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.service.ModelApiCode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.knowledge.entity.*;
import com.serliunx.langchain.knowledge.mapper.*;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.knowledge.service.ApplicationWebhookService;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.serliunx.langchain.knowledge.service.ResourceQuotaCode;
import com.serliunx.langchain.knowledge.service.AdministrationCode;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * 按租约分文档生成旁路索引，核对全库快照后一次发布，任何失败都保留原索引。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix="jarvis.knowledge.index",name="enabled",havingValue="true",matchIfMissing=true)
public class KnowledgeRebuildWorker {
    private final KnowledgeRebuildMapper jobs;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeDocumentChunkMapper chunks;
    private final KnowledgeBaseMapper libraries;
    private final KnowledgeFileMapper files;
    private final KnowledgeDocumentStorage storage;
    private final IndexIntelligence intelligence;
    private final KnowledgeDocumentIndexProperties properties;
    private final ApplicationWebhookService webhooks;
    private final TransactionTemplate transaction;
    private final WorkloadService workload;

    @Value("${spring.servlet.multipart.max-file-size:200MB}")
    private DataSize maxSize;

    /** 独占领取一项重建中的单份文档，过期任务可由其他进程接续。 */
    public void poll() {
        var job = transaction.execute(tx -> {
            var task = workload.next(true, OffsetDateTime.now(), properties.maxAttempts());
            if (task == null) return null;
            var row = jobs.selectOne(Wrappers.<KnowledgeRebuildEntity>lambdaQuery()
                    .eq(KnowledgeRebuildEntity::getId, task)
                    .apply("NOT paused")
                    .apply("(status='PENDING' OR (status='PROCESSING' AND lease_until < now()))")
                    .orderByAsc(KnowledgeRebuildEntity::getUpdatedAt).last("LIMIT 1 FOR UPDATE SKIP LOCKED"));
            if (row == null) return null;
            if (row.getItemAttempts() >= properties.maxAttempts()) {
                fail(row, "单份文档连续处理超时，请检查文件和模型服务后重新提交");
                return null;
            }
            row.setItemAttempts(row.getItemAttempts() + 1);
            row.setStatus("PROCESSING");
            row.setClaimId(UUID.randomUUID());
            row.setLeaseUntil(OffsetDateTime.now().plus(properties.claimLease()));
            row.setUpdatedAt(OffsetDateTime.now());
            jobs.updateById(row);
            return row;
        });
        if (job == null) return;
        try (var lease = workload.heartbeat(job.getId(), job.getClaimId(), true)) {
            UUID docId = jobs.next(job.getId());
            var doc = docId == null ? null : documents.selectById(docId);
            if (doc == null) throw changed();
            var staged = prepare(job,doc);
            transaction.executeWithoutResult(tx -> {
                boolean complete = job.getProcessed() + 1 == job.getTotal();
                // 与删除、修改引用保持相同加锁顺序，先锁知识库，再锁任务、文档和快照条目。
                var base = complete ? lockLibrary(job) : null;
                if (!lock(job)) return;
                if (complete) lockDocuments(job);
                if (jobs.finishItem(job.getId(),docId) != 1) throw changed();
                for (var piece : staged) jobs.stage(job.getId(),piece);
                if (complete) publish(job, base);
                jobs.update(Wrappers.<KnowledgeRebuildEntity>lambdaUpdate()
                        .eq(KnowledgeRebuildEntity::getId,job.getId())
                        .set(KnowledgeRebuildEntity::getStatus,complete ? "READY" : "PROCESSING")
                        .setSql("processed=processed+1,item_attempts=0,claim_id=null,lease_until=now(),updated_at=now()"));
            });
        } catch (RuntimeException | IOException failure) {
            log.warn("整库索引任务 {} 失败，类型 {}",job.getId(),failure.getClass().getSimpleName());
            var quota = ResourceQuotaCode.detect(failure);
            if (quota != null && ((quota.apiCode()==AdministrationCode.BUSY || quota.apiCode()==ModelApiCode.CAPACITY)
                    || (quota.apiCode()==AdministrationCode.UNAVAILABLE || quota.apiCode()==ModelApiCode.UNAVAILABLE) && job.getItemAttempts()<properties.maxAttempts())) {
                jobs.update(Wrappers.<KnowledgeRebuildEntity>lambdaUpdate()
                        .eq(KnowledgeRebuildEntity::getId, job.getId())
                        .eq(KnowledgeRebuildEntity::getClaimId, job.getClaimId()).apply("lease_until>now()")
                        .set(KnowledgeRebuildEntity::getClaimId, null)
                        .set(KnowledgeRebuildEntity::getLeaseUntil, OffsetDateTime.now().plusSeconds(5))
                        .set((quota.apiCode()==AdministrationCode.BUSY || quota.apiCode()==ModelApiCode.CAPACITY), KnowledgeRebuildEntity::getItemAttempts,
                                job.getItemAttempts()-1));
                return;
            }
            String message = quota != null ? quota.getReason() : switch (failure) {
                case KnowledgeEmbeddingException e -> e.getMessage();
                case KnowledgeDocumentChunker.InvalidDocumentException e -> e.getMessage();
                case ConcurrentModificationException e -> "库设置或文档已变化，请重新提交";
                case IOException e -> "无法读取原文件，请检查原件或对象存储";
                default -> "索引构建失败，请检查模型配置和原文件";
            };
            transaction.executeWithoutResult(tx -> {
                if (lock(job)) fail(job, message);
            });
        }
    }

    private void fail(KnowledgeRebuildEntity job, String message) {
        jobs.clean(job.getId());
        jobs.update(Wrappers.<KnowledgeRebuildEntity>lambdaUpdate()
                .eq(KnowledgeRebuildEntity::getId, job.getId()).set(KnowledgeRebuildEntity::getError, message)
                .setSql("status='FAILED',claim_id=null,lease_until=null,updated_at=now()"));
    }

    private boolean lock(KnowledgeRebuildEntity job) {
        return jobs.selectOne(Wrappers.<KnowledgeRebuildEntity>lambdaQuery()
                .eq(KnowledgeRebuildEntity::getId,job.getId()).eq(KnowledgeRebuildEntity::getClaimId,job.getClaimId())
                .apply("lease_until > now()").last("FOR UPDATE")) != null;
    }

    private List<KnowledgeDocumentChunkEntity> prepare(KnowledgeRebuildEntity job, KnowledgeDocumentEntity doc)
            throws IOException {
        var config = intelligence.settings(job.getKnowledgeBaseId());
        var profile = new EmbeddingProfile(job.getProvider(),job.getModel(),job.getDimensions());
        List<KnowledgeDocumentChunkEntity> pieces;
        if (Boolean.TRUE.equals(doc.getCurated())) {
            pieces = chunks.selectList(Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                    .select(KnowledgeDocumentChunkEntity.class, f -> !f.getProperty().equals("embedding"))
                    .eq(KnowledgeDocumentChunkEntity::getDocumentId,doc.getId())
                    .orderByAsc(KnowledgeDocumentChunkEntity::getChunkIndex));
        } else {
            var source = files.selectIndexSource(job.getKnowledgeBaseId(),doc.getId());
            if (source == null) throw changed();
            int length = job.isResetChunking() || doc.getChunkSizeCharacters()==null
                    ? job.getChunkSize() : doc.getChunkSizeCharacters();
            int overlap = job.isResetChunking() || doc.getChunkOverlapCharacters()==null
                    ? job.getChunkOverlap() : doc.getChunkOverlapCharacters();
            pieces = new ArrayList<>();
            try (var stream = storage.openFile(source.getOwnerAccountId(),source.storageId(),
                    source.getLegacyKnowledgeBaseId(),source.getStorageBucket())) {
                for (TextChunk text : intelligence.split(source.getOwnerAccountId(),config,profile,stream,doc.getFormat(),
                        KnowledgeDocumentInput.limit(maxSize),
                        length,overlap, () -> renew(job),doc.getId(),null)) {
                    var piece = new KnowledgeDocumentChunkEntity();
                    piece.setId(UUID.randomUUID());
                    piece.setDisabled(false);
                    piece.setDocumentId(doc.getId());
                    piece.setChunkIndex(pieces.size());
                    piece.setContent(text.content());
                    piece.setHeadingPath(text.headingPath());
                    piece.setPageNumber(text.pageNumber());
                    piece.setSheetName(text.sheetName());
                    piece.setCellRange(text.cellRange());
                    pieces.add(piece);
                }
            }
        }
        if (pieces.isEmpty() || (long)pieces.size()*job.getDimensions()>24_000_000) {
            throw new IllegalArgumentException("切片数量或维度超出范围");
        }
        var incremental = intelligence.prepare(config,doc.getId(),profile,KnowledgeEmbeddingInput.CONTEXT_VERSION);
        for (int i=0;i<pieces.size();i+=properties.embeddingBatchSize()) {
            var group = pieces.subList(i,Math.min(i+properties.embeddingBatchSize(),pieces.size()));
            var vectors = incremental.vectors(group.stream().map(c -> KnowledgeEmbeddingInput.document(
                    KnowledgeEmbeddingInput.CONTEXT_VERSION,profile.model(),c.getHeadingPath(),c.getContent())).toList());
            for (int j=0;j<group.size();j++) group.get(j).setEmbedding(vectors.get(j));
            renew(job);
        }
        return pieces;
    }

    private void renew(KnowledgeRebuildEntity job) {
        if (jobs.update(Wrappers.<KnowledgeRebuildEntity>lambdaUpdate()
                .eq(KnowledgeRebuildEntity::getId,job.getId()).eq(KnowledgeRebuildEntity::getClaimId,job.getClaimId())
                .apply("lease_until>now()").set(KnowledgeRebuildEntity::getLeaseUntil,OffsetDateTime.now().plus(properties.claimLease()))
                .setSql("updated_at=now()")) != 1) throw changed();
    }

    private KnowledgeBaseEntity lockLibrary(KnowledgeRebuildEntity job) {
        var base = libraries.selectOne(Wrappers.<KnowledgeBaseEntity>lambdaQuery()
                .eq(KnowledgeBaseEntity::getId,job.getKnowledgeBaseId()).last("FOR UPDATE"));
        if (base == null || !Objects.equals(base.getSearchRevision(),job.getRevision())) throw changed();
        return base;
    }

    private void lockDocuments(KnowledgeRebuildEntity job) {
        int count = documents.selectList(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .select(KnowledgeDocumentEntity::getId).eq(KnowledgeDocumentEntity::getKnowledgeBaseId,job.getKnowledgeBaseId())
                .orderByAsc(KnowledgeDocumentEntity::getId).last("FOR UPDATE")).size();
        if (count != job.getTotal()) throw changed();
    }

    private void publish(KnowledgeRebuildEntity job, KnowledgeBaseEntity base) {
        int count = job.getTotal();
        if (jobs.verified(job) != count) throw changed();
        jobs.removePrevious(job.getId());
        jobs.publish(job.getId());
        if (jobs.activate(job) != count) throw changed();
        libraries.update(Wrappers.<KnowledgeBaseEntity>lambdaUpdate()
                .eq(KnowledgeBaseEntity::getId,base.getId())
                .eq(KnowledgeBaseEntity::getOwnerAccountId,base.getOwnerAccountId())
                .set(KnowledgeBaseEntity::getEmbeddingProvider,job.getProvider())
                .set(KnowledgeBaseEntity::getEmbeddingModel,job.getModel())
                .set(KnowledgeBaseEntity::getEmbeddingDimensions,job.getDimensions())
                .set(KnowledgeBaseEntity::getChunkSizeCharacters,job.getChunkSize())
                .set(KnowledgeBaseEntity::getChunkOverlapCharacters,job.getChunkOverlap())
                .setSql("updated_at=now(),search_revision=gen_random_uuid()"));
        jobs.clean(job.getId());
        webhooks.rebuilt(base.getId());
    }

    private static ConcurrentModificationException changed() {
        return new ConcurrentModificationException("索引快照已失效");
    }
}
