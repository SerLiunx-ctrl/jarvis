package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.mapper.KnowledgeFileMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.framework.common.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

/**
 * 为已发布的独立图片提取本地外观特征，按版本和租约提交，复用系统向量化并发限制。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@ConditionalOnProperty(prefix = "jarvis.knowledge.index", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class VisualLookupWorker {
    private final JdbcTemplate db;
    private final WorkloadService workload;
    private final KnowledgeFileMapper files;
    private final KnowledgeDocumentStorage storage;
    private final KnowledgeSearchMapper search;

    private record Item(UUID owner,UUID library,UUID document,int version) {}

    /** 在数据库领取当前版本，原件替换或文档移除后旧任务不能提交。 */
    @Scheduled(fixedDelayString="${jarvis.knowledge.search.picture-interval:5s}",
            initialDelayString="${jarvis.knowledge.search.picture-interval:5s}")
    public void poll() {
        for(int i=0;i<4;i++) {
            var lease=UUID.randomUUID();
            var items=db.query("""
                WITH candidate AS MATERIALIZED (
                 SELECT b.owner_account_id AS owner,b.id AS library,d.id,d.indexed_version
                 FROM knowledge_effective_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id
                 LEFT JOIN knowledge_image_signature s ON s.document_id=d.id
                 WHERE d.format IN ('JPEG','PNG') AND d.indexed_at IS NOT NULL AND d.source_version=d.indexed_version
                   AND (s.file_version IS DISTINCT FROM d.indexed_version OR (s.appearance IS NULL AND s.retry_at<=now()))
                   AND EXISTS(SELECT FROM sys_effective_permission p WHERE p.account_id=b.owner_account_id
                              AND p.permission='kb:search')
                 ORDER BY d.indexed_at,d.id LIMIT 1
                ), claimed AS (
                 INSERT INTO knowledge_image_signature AS s(document_id,file_version,lease_id,retry_at)
                 SELECT id,indexed_version,?,now()+interval '3 minutes' FROM candidate
                 ON CONFLICT(document_id) DO UPDATE SET file_version=excluded.file_version,lease_id=excluded.lease_id,
                     appearance=null,retry_at=excluded.retry_at,reason=null
                 WHERE s.file_version<excluded.file_version OR
                   (s.file_version=excluded.file_version AND s.appearance IS NULL AND s.retry_at<=now())
                 RETURNING document_id
                )
                SELECT c.* FROM candidate c JOIN claimed q ON q.document_id=c.id
                """,(rs,n)->new Item(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                        rs.getObject(3,UUID.class),rs.getInt(4)),lease);
            if(items.isEmpty()) return;
            var item=items.getFirst();
            try {
                var vector=workload.manual(item.owner(),()->features(item));
                if(vector==null) continue;
                var schema=quotedSchema(search.findVectorExtensionSchema());
                db.update("""
                    UPDATE knowledge_image_signature s SET appearance=CAST(? AS %s.vector),lease_id=null,reason=null
                    FROM knowledge_effective_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id
                    WHERE s.document_id=d.id AND d.id=? AND b.owner_account_id=? AND d.indexed_version=s.file_version
                      AND d.source_version=d.indexed_version AND s.lease_id=? AND s.retry_at>now()
                    """.formatted(schema),VisualLookupFeatures.literal(vector),item.document(),item.owner(),lease);
            } catch(RuntimeException ex) {
                boolean busy=ex instanceof ApiException e && e.apiCode()==com.serliunx.langchain.knowledge.service.AdministrationCode.BUSY;
                db.update("""
                    UPDATE knowledge_image_signature SET lease_id=null,reason=?,retry_at=now()+?*interval '1 second'
                    WHERE document_id=? AND lease_id=?
                    """,busy?null:"读取图片失败或图片超过限制",busy?30:3600,item.document(),lease);
            }
        }
    }

    private float[] features(Item item) {
        var file=files.selectIndexSource(item.library(),item.document());
        if(file==null || !file.getOwnerAccountId().equals(item.owner()) || file.getCurrentVersion()!=item.version()) return null;
        try(var in=storage.openFile(item.owner(),file.storageId(),file.getLegacyKnowledgeBaseId(),file.getStorageBucket())) {
            return VisualLookupFeatures.extract(in);
        } catch(IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 仅用于引用数据库系统目录中读取的扩展模式。 */
    public static String quotedSchema(String name) {
        return "\""+name.replace("\"","\"\"")+"\"";
    }
}
