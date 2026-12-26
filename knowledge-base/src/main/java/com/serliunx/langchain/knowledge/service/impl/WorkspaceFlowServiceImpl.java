package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.WorkspaceFlow.*;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.IndexWorkspace.Migration;
import com.serliunx.langchain.knowledge.service.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 处理账号任务状态机、有效期、操作通知和带版本校验的文本保存。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class WorkspaceFlowServiceImpl implements WorkspaceFlowService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final KnowledgeDocumentService documents;
    private final IndexWorkspaceService indexing;
    private final KnowledgeFileService files;

    private <T> PageResult<T> page(String sql, PageQuery page, Class<T> type, String sort, Object... arguments) {
        Long total=db.queryForObject("SELECT count(*) FROM ("+sql+") v",Long.class,arguments);
        var args=new ArrayList<>(Arrays.asList(arguments));
        args.add(page.size());
        args.add((long)(page.page()-1)*page.size());
        var items=db.query("SELECT to_jsonb(v)::text FROM ("+sql+") v ORDER BY "+sort+" LIMIT ? OFFSET ?",
                (rs,n)->json.readValue(rs.getString(1),type),args.toArray());
        return new PageResult<>(items,page.page(),page.size(),total);
    }

    /** 筛选后台任务。 */
    @Override
    public PageResult<Item> tasks(UUID owner, PageQuery page, UUID knowledgeBaseId, String kind, String state, String name) {
        return page("""
                SELECT kind,id,"knowledgeBaseId",library,name,state,stage,processed,total,error,"updatedAt",priority
                FROM kb_work_item WHERE owner=? AND (?::uuid IS NULL OR "knowledgeBaseId"=?)
                AND (?::text IS NULL OR kind=?) AND (?::text IS NULL OR state=?)
                AND strpos(lower(name),lower(?))>0
                """,page,Item.class,"\"updatedAt\" DESC,id",owner,knowledgeBaseId,knowledgeBaseId,
                kind,kind,state,state,Objects.toString(name,"").strip());
    }

    /** 控制后台任务。 */
    @Override
    @Transactional
    public void change(UUID owner, Change body) {
        if (body.id()==null || body.action()==null || !("DOCUMENT".equals(body.kind()) || "REBUILD".equals(body.kind()))) {
            throw INVALID.error("请指定文档索引或整库重建任务及操作");
        }
        var id=body.id();
        String action=body.action();
        var task=db.query("SELECT \"knowledgeBaseId\",state FROM kb_work_item WHERE owner=? AND id=? AND kind=?",
                (rs,n)->new Target(rs.getObject(1,UUID.class),rs.getString(2)),owner,id,body.kind())
                .stream().findFirst().orElseThrow(()->MISSING.error("未找到任务"));
        boolean retry="RETRY".equals(action), pause="PAUSE".equals(action), cancel="CANCEL".equals(action);
        String current=task.state();
        if ("DOCUMENT".equals(body.kind()) && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM knowledge_document WHERE id=? AND knowledge_base_id=?
                  AND review_state NOT IN ('PUBLISHED','APPROVED'))
                """,Boolean.class,id,task.library()))) throw CONFLICT.error("请在文档审核中处理此任务");
        if (!(retry && Set.of("FAILED","CANCELLED").contains(current)
                || pause && Set.of("PENDING","PROCESSING").contains(current)
                || "RESUME".equals(action) && "PAUSED".equals(current)
                || cancel && Set.of("PAUSED","PENDING","PROCESSING").contains(current))) {
            throw CONFLICT.error("当前状态不支持此操作，请刷新列表");
        }
        boolean doc=body.kind().equals("DOCUMENT");
        if (retry) {
            if (doc) documents.reindex(owner,task.library(),id);
            else {
                var config=db.queryForObject("SELECT * FROM knowledge_rebuild WHERE id=? AND knowledge_base_id=?",
                        (rs,n)->new Migration(task.library(),rs.getString("provider"),rs.getString("model"),
                                rs.getInt("dimensions"),rs.getInt("chunk_size"),rs.getInt("chunk_overlap"),
                                rs.getBoolean("reset_chunking")),id,task.library());
                indexing.migrate(owner,config);
            }
            return;
        }
        String target=cancel?"FAILED":"PENDING";
        String error=cancel?"用户已取消":null;
        String guard=" WHERE id=? AND knowledge_base_id=? AND status=? AND paused=?";
        String statement=doc ? """
                UPDATE knowledge_document SET paused=?,status=?,last_error=?,claim_id=null,lease_until=null,
                attempt_count=0,next_attempt_at=now(),index_progress_at=now(),index_total_chunks=null,
                index_stage=null,index_processed_chunks=0
                """ : """
                UPDATE knowledge_rebuild SET paused=?,status=?,error=?,claim_id=null,lease_until=null,
                item_attempts=0,updated_at=now()
                """;
        int changed=db.update(statement+guard,pause,target,error,id,task.library(),
                "PAUSED".equals(current)?"PENDING":current,"PAUSED".equals(current));
        if (changed>0 && cancel && !doc) db.update("DELETE FROM knowledge_rebuild_piece WHERE job_id=?",id);
        if (changed==0) throw CONFLICT.error("任务状态已变化，请刷新重试");
    }

    private record Target(UUID library,String state) {}

    /** 查看通知。 */
    @Override
    public PageResult<Notice> notices(UUID owner, PageQuery page, Boolean unread) {
        return page("""
                SELECT n.id,n.category,n.message,n.at,r.notice_id IS NOT NULL AS seen
                FROM kb_notice n LEFT JOIN kb_notice_read r ON r.account_id=n.owner AND r.notice_id=n.id
                WHERE n.owner=? AND n.at>=now()-interval '32 days' AND (NOT ? OR r.notice_id IS NULL)
                """,page,Notice.class,"at DESC,id",owner,Boolean.TRUE.equals(unread));
    }

    /** 标记通知已读。 */
    @Override
    public void mark(UUID owner, Receipt body) {
        db.update("""
                INSERT INTO kb_notice_read(account_id,notice_id)
                SELECT owner,id FROM kb_notice WHERE owner=? AND at>=now()-interval '32 days'
                AND (?::text IS NULL OR id=?) ON CONFLICT DO NOTHING
                """,owner,body.id(),body.id());
    }

    /** 查看文档自定义属性与有效期。 */
    @Override
    public Metadata metadata(UUID owner, UUID knowledgeBaseId, UUID documentId) {
        return db.query("""
                SELECT d.search_revision,d.valid_from,d.valid_until,d.metadata::text FROM knowledge_document d
                JOIN knowledge_base b ON b.id=d.knowledge_base_id WHERE b.owner_account_id=? AND b.id=? AND d.id=?
                """,(rs,n)->new Metadata(knowledgeBaseId,documentId,rs.getObject(1,UUID.class),
                rs.getObject(2,OffsetDateTime.class),rs.getObject(3,OffsetDateTime.class),
                json.readValue(rs.getString(4),new tools.jackson.core.type.TypeReference<Map<String,String>>(){})),
                owner,knowledgeBaseId,documentId).stream().findFirst().orElseThrow(()->MISSING.error("文档不存在"));
    }

    /** 修改文档自定义属性与有效期。 */
    @Override
    @Transactional
    public Metadata update(UUID owner, Metadata body) {
        if (body.validFrom()!=null && body.validUntil()!=null && !body.validFrom().isBefore(body.validUntil())) {
            throw INVALID.error("生效时间须早于失效时间");
        }
        var fields=KnowledgeSearchFilters.normalizeMetadata(body.metadata());
        if (db.update("""
                UPDATE knowledge_document d SET metadata=?::jsonb,valid_from=?,valid_until=?,search_revision=gen_random_uuid()
                FROM knowledge_base b WHERE b.owner_account_id=? AND b.id=? AND d.knowledge_base_id=b.id
                AND d.id=? AND d.search_revision=?
                """,json.writeValueAsString(fields),body.validFrom(),body.validUntil(),owner,body.knowledgeBaseId(),
                body.documentId(),body.revision())!=1) throw CONFLICT.error("文档已变化，请刷新后重试");
        db.update("UPDATE knowledge_base SET updated_at=now(),search_revision=gen_random_uuid() WHERE id=? AND owner_account_id=?",
                body.knowledgeBaseId(),owner);
        return metadata(owner,body.knowledgeBaseId(),body.documentId());
    }

    private static final int EDIT_LIMIT=2*1024*1024;

    /** 读取可编辑原文。 */
    @Override
    public Text text(UUID owner, UUID fileId) {
        var file=files.find(owner,fileId);
        if (!Set.of("MARKDOWN","TXT").contains(file.format()) || file.sizeBytes()>EDIT_LIMIT) {
            throw INVALID.error("在线编辑支持 2 MiB 以内的 TXT 和 Markdown");
        }
        try (var stream=files.openDownload(owner,fileId).content()) {
            byte[] data=stream.readNBytes(EDIT_LIMIT+1);
            if (data.length>EDIT_LIMIT) throw CONFLICT.error("文件已更新，请刷新后重试");
            return new Text(fileId,file.currentVersion(),new String(data, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw UNAVAILABLE.error("原文读取失败");
        }
    }

    /** 保存文本为新文件版本。 */
    @Override
    @Transactional
    public Text save(UUID owner, Text body) {
        if (body.content()==null || body.content().isBlank() || body.content().indexOf(0)>=0) {
            throw INVALID.error("正文不能为空或包含空字符");
        }
        byte[] data=body.content().getBytes(StandardCharsets.UTF_8);
        if (data.length>EDIT_LIMIT) throw INVALID.error("在线编辑上限为 2 MiB");
        var names=db.queryForList("""
                SELECT file_name FROM knowledge_file WHERE owner_account_id=? AND id=? AND current_version=?
                    AND format IN ('MARKDOWN','TXT') FOR UPDATE
                """,String.class,owner,body.fileId(),body.version());
        if (names.isEmpty()) throw CONFLICT.error("文件版本已变化，请保留编辑内容并重新打开");
        var updated=files.replace(owner,body.fileId(),names.getFirst(),data.length,new ByteArrayInputStream(data));
        return new Text(updated.id(),updated.currentVersion(),body.content());
    }
}
