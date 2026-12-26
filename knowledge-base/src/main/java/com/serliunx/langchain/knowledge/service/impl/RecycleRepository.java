package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.*;
import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 在单个数据库事务内移出或恢复资料及索引，原件永久清除在提交之后执行。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Repository
@RequiredArgsConstructor
class RecycleRepository {
    private final JdbcTemplate db;
    private final KnowledgeDocumentStorage storage;
    private static final List<String> BASE = List.of("knowledge_intelligence","kb_processing","kb_snapshot");
    private static final List<String> DOCUMENT = List.of("knowledge_document_chunk","knowledge_chunk_history",
            "collaboration_restriction","kb_processing_result");

    record Item(UUID id,String kind,UUID target) {}

    Item lock(UUID owner,UUID entry) {
        return db.query("SELECT kind,target_id FROM kb_trash WHERE owner_id=? AND id=? FOR UPDATE",
                (rs,n)->new Item(entry,rs.getString(1),rs.getObject(2,UUID.class)),owner,entry)
                .stream().findFirst().orElseThrow(()->MISSING.error("回收项不存在"));
    }

    // 表名、列和关系条件仅来自下方固定清单。正文与向量逐行转存，避免在 JVM 中加载整库。
    private void copy(UUID entry,String relation,String filter,UUID id) {
        db.update("INSERT INTO kb_trash_record SELECT ?,?,to_jsonb(t)-'body_search_terms'-'tags' FROM "
                +relation+" t WHERE "+filter,entry,relation,id);
    }

    private String libraryName(UUID library, UUID owner) {
        return db.queryForList("SELECT name FROM knowledge_base WHERE id=? AND owner_account_id=? FOR UPDATE",
                String.class,library,owner).stream().findFirst().orElseThrow(
                com.serliunx.langchain.knowledge.web.KnowledgeApiException::missingLibrary);
    }

    private String required(String sql,Object... args) {
        return db.queryForList(sql,String.class,args).stream().findFirst().orElseThrow(()->MISSING.error("未找到可操作的资源"));
    }

    void move(UUID owner,String kind,UUID library,UUID id,int days) {
        UUID entry=UUID.randomUUID();
        boolean file=kind.equals("FILE"),whole=kind.equals("LIBRARY");
        long size=0;
        String name;
        if(file) {
            name=required("SELECT file_name FROM knowledge_file WHERE owner_account_id=? AND id=? FOR UPDATE",owner,id);
            if(Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT FROM knowledge_document WHERE file_id=?)",Boolean.class,id)))
                throw new com.serliunx.langchain.framework.common.web.ApiException(org.springframework.http.HttpStatus.CONFLICT,
                        com.serliunx.langchain.knowledge.service.KnowledgeFileApiCode.FILE_REFERENCED,"文件仍被知识库引用，请先移除引用");
            size=db.queryForObject("SELECT sum(size_bytes) FROM sys_file_objects WHERE file_id=?",Long.class,id);
        } else {
            if(whole) library=id;
            name=required("SELECT name FROM knowledge_base WHERE owner_account_id=? AND id=? FOR UPDATE",owner,library);
            if(!whole) name=required("SELECT file_name FROM knowledge_document WHERE id=? AND knowledge_base_id=? FOR UPDATE",id,library);
            else size=db.queryForObject("SELECT coalesce(sum(size_bytes),0) FROM kb_snapshot WHERE knowledge_base_id=?",Long.class,id);
            db.queryForList("SELECT id FROM knowledge_document WHERE knowledge_base_id=? AND (? OR id=?) ORDER BY id FOR UPDATE",UUID.class,library,whole,id);
        }
        db.update("""
                INSERT INTO kb_trash(id,owner_id,kind,target_id,name,bytes,expires_at)
                VALUES (?,?,?,?,?,?,now()+?*interval '1 day')
                """,entry,owner,kind,id,name,size,days);
        if(file) {
            copy(entry,"knowledge_file","id=?",id);
            copy(entry,"knowledge_file_version","file_id=?",id);
            db.update("DELETE FROM knowledge_file WHERE id=? AND owner_account_id=?",id,owner);
            return;
        }
        if(whole) {
            copy(entry,"knowledge_base","id=?",id);
            for(String relation:BASE) copy(entry,relation,"knowledge_base_id=?",id);
            db.update("""
                    INSERT INTO kb_trash_part SELECT ?,p.* FROM kb_snapshot_part p JOIN kb_snapshot s ON s.id=p.snapshot_id
                    WHERE s.knowledge_base_id=?
                    """,entry,id);
        }
        String condition=whole?"knowledge_base_id=?":"id=?";
        copy(entry,"knowledge_document",condition,id);
        copy(entry,"knowledge_search_rule",whole?"knowledge_base_id=?":"document_id=?",id);
        for(String relation:DOCUMENT) copy(entry,relation,"document_id IN (SELECT id FROM knowledge_document WHERE "+condition+")",id);
        if(whole) db.update("DELETE FROM knowledge_base WHERE id=? AND owner_account_id=?",id,owner);
        else {
            db.update("DELETE FROM knowledge_document WHERE id=? AND knowledge_base_id=?",id,library);
            refresh(library,owner);
        }
    }

    private void refresh(UUID library,UUID owner) {
        db.update("UPDATE knowledge_base SET search_revision=gen_random_uuid(),updated_at=now() WHERE id=? AND owner_account_id=?",
                library,owner);
    }

    private void put(UUID entry,String relation) {
        String columns=db.queryForObject("""
                SELECT string_agg(quote_ident(attname),',' ORDER BY attnum) FROM pg_attribute
                WHERE attrelid=?::regclass AND attnum>0 AND NOT attisdropped AND attgenerated='' AND attidentity=''
                """,String.class,relation);
        db.update("INSERT INTO "+relation+"("+columns+") SELECT "+columns+" FROM "
                +"(SELECT (jsonb_populate_record(NULL::"+relation+",body)).* FROM kb_trash_record "
                +"WHERE entry_id=? AND relation_name=?) saved",entry,relation);
    }

    void restore(UUID owner,Item item) {
        UUID entry=item.id();
        boolean whole=item.kind().equals("LIBRARY");
        db.update("UPDATE kb_trash SET charged=false WHERE id=? AND owner_id=?",entry,owner);
        try {
            if(item.kind().equals("FILE")) {
                put(entry,"knowledge_file");
                put(entry,"knowledge_file_version");
            } else {
                UUID library=item.target();
                if(whole) {
                    put(entry,"knowledge_base");
                    db.update("UPDATE knowledge_base SET enabled=false WHERE id=? AND owner_account_id=?",library,owner);
                    for(String relation:BASE) put(entry,relation);
                    db.update("INSERT INTO kb_snapshot_part SELECT snapshot_id,sequence_no,content FROM kb_trash_part WHERE entry_id=?",entry);
                } else {
                    library=db.queryForObject("SELECT (body->>'knowledge_base_id')::uuid FROM kb_trash_record "
                            +"WHERE entry_id=? AND relation_name='knowledge_document'",UUID.class,entry);
                    libraryName(library,owner);
                }
                var files=db.queryForList("""
                        SELECT (body->>'file_id')::uuid FROM kb_trash_record WHERE entry_id=? AND relation_name='knowledge_document'
                        """,UUID.class,entry);
                if(!files.isEmpty()) {
                    int matched=db.queryForList("""
                            SELECT f.id FROM kb_trash_record r JOIN knowledge_file f ON (r.body->>'file_id')::uuid=f.id
                            WHERE r.entry_id=? AND r.relation_name='knowledge_document' AND f.owner_account_id=?
                              AND f.current_version=(r.body->>'source_version')::int ORDER BY f.id FOR SHARE OF f
                            """,UUID.class,entry,owner).size();
                    if(matched!=files.size()) throw CONFLICT.error("原件已移除或版本变化，请先恢复原件。新版本需重新引用");
                }
                db.update("""
                        UPDATE kb_trash_record SET body=body || jsonb_build_object('claim_id',NULL,'lease_until',NULL,
                          'status',CASE WHEN body->>'status'='PROCESSING' THEN 'PENDING' ELSE body->>'status' END,
                          'next_attempt_at',now(),'search_revision',gen_random_uuid(),'review_revision',gen_random_uuid())
                        WHERE entry_id=? AND relation_name='knowledge_document'
                        """,entry);
                boolean review = !whole && Boolean.TRUE.equals(db.queryForObject(
                        "SELECT kb_review_required(?)",Boolean.class,library));
                boolean reprocess = review || (!whole && Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS(SELECT FROM kb_processing WHERE knowledge_base_id=? AND sensitive_mode IN ('MASK','BLOCK'))
                        """,Boolean.class,library)));
                if (reprocess) {
                    if (Boolean.TRUE.equals(db.queryForObject("""
                            SELECT EXISTS(SELECT FROM kb_trash_record WHERE entry_id=? AND relation_name='knowledge_document'
                                AND (body->>'curated')::boolean)
                            """,Boolean.class,entry))) {
                        throw CONFLICT.error("当前知识库启用了审核或敏感处理，无法直接恢复人工切片，请重新引用原件");
                    }
                    db.update("""
                            UPDATE kb_trash_record SET body=body || jsonb_build_object(
                              'review_state',CASE WHEN body->>'review_state'='ARCHIVED' THEN 'ARCHIVED'
                                  WHEN ? OR body->>'review_state' IN ('DRAFT','PENDING','REJECTED') THEN 'DRAFT' ELSE 'APPROVED' END,
                              'indexed_version',null,'indexed_at',null,'status','PENDING','approved_version',null,
                              'paused',false,'curated',false,'chunk_count',null,'index_stage',null,'attempt_count',0,
                              'index_processed_chunks',0,'index_total_chunks',null,'index_progress_at',null,'last_error',null)
                            WHERE entry_id=? AND relation_name='knowledge_document'
                            """,review,entry);
                }
                put(entry,"knowledge_document");
                for (String relation : DOCUMENT) {
                    if (!reprocess || relation.equals("collaboration_restriction")) put(entry,relation);
                }
                put(entry,"knowledge_search_rule");
                refresh(library,owner);
            }
        } catch(DataIntegrityViolationException conflict) {
            throw CONFLICT.error("资源已存在或关联配置不可用，恢复已回滚");
        }
        db.update("DELETE FROM kb_trash WHERE id=? AND owner_id=?",entry,owner);
    }

    void purge(UUID owner,Item item) {
        if(item.kind().equals("FILE")) {
            db.query("""
                    SELECT DISTINCT coalesce((body->>'object_id')::uuid,(body->>'id')::uuid),
                            (body->>'legacy_knowledge_base_id')::uuid,body->>'storage_bucket'
                    FROM kb_trash_record WHERE entry_id=? AND relation_name IN ('knowledge_file','knowledge_file_version')
                    """,(org.springframework.jdbc.core.RowCallbackHandler) rs->storage.deleteFileAfterCommit(owner,
                    rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3)),item.id());
        }
        db.update("DELETE FROM kb_trash WHERE id=? AND owner_id=?",item.id(),owner);
    }

    /** 多实例跳过其他实例已领取的记录，分批清理到期资源。 */
    @Scheduled(fixedDelayString="PT1H",initialDelayString="PT1M")
    @Transactional
    public void expire() {
        var due=db.query("""
                SELECT id,owner_id FROM kb_trash WHERE expires_at<=now() ORDER BY expires_at LIMIT 50 FOR UPDATE SKIP LOCKED
                """,(rs,n)->new UUID[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)});
        for(var row:due) purge(row[1],lock(row[1],row[0]));
        db.update("DELETE FROM kb_publish_event WHERE published_at<now()-interval '32 days'");
    }
}
