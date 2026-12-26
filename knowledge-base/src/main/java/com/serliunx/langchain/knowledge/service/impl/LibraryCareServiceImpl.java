package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.LibraryCare.*;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import com.serliunx.langchain.knowledge.service.*;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.*;
import java.time.OffsetDateTime;
import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 处理本人文档的审核发布、版本追溯、回收和工作区检索。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class LibraryCareServiceImpl implements LibraryCareService {
    private final JdbcTemplate db;
    private final AccessPolicyService policy;
    private final KnowledgeDocumentStorage storage;
    private final ObjectMapper json;
    private final RecycleRepository bin;

    private <T> PageResult<T> paginate(String sql, String order, PageQuery page, RowMapper<T> read, Object... args) {
        var values=new ArrayList<>(Arrays.asList(args));
        Long total=db.queryForObject("SELECT count(*) FROM ("+sql+") result",Long.class,args);
        values.add(page.size());
        values.add((page.page()-1L)*page.size());
        return new PageResult<>(db.query(sql+" ORDER BY "+order+" LIMIT ? OFFSET ?",read,values.toArray()),
                page.page(),page.size(),total);
    }

    private static String clean(String value) {
        String text=Objects.toString(value,"").strip();
        if (text.length()>500) throw INVALID.error("输入内容不得超过 500 字符");
        return text;
    }

    /** 查看当前知识库的发布策略。 */
    @Override
    public Publication config(UUID owner, UUID library) {
        return db.query("""
                SELECT id,review_required,EXISTS(SELECT FROM kb_processing WHERE knowledge_base_id=b.id AND sensitive_mode='REVIEW')
                FROM knowledge_base b WHERE owner_account_id=? AND id=?
                """,(rs,i)->new Publication(library,rs.getBoolean(2),rs.getBoolean(3)),owner,library)
                .stream().findFirst().orElseThrow(()->KnowledgeApiException.missingLibrary());
    }

    /** 只影响此后提交的新原件，已有待审记录需要完成审核。 */
    @Override @Transactional
    public void configure(UUID owner,Publication input) {
        if(db.update("UPDATE knowledge_base SET review_required=?,updated_at=now() WHERE id=? AND owner_account_id=?",
                input.required(),input.knowledgeBaseId(),owner)==0) throw KnowledgeApiException.missingLibrary();
        policy.audit(owner,"修改文档审核",input.knowledgeBaseId().toString(),input.required()?"开启":"关闭");
    }

    /** 查询文档及当前审核修订号。 */
    @Override
    public PageResult<Review> reviews(UUID owner, UUID library,String state,String q,PageQuery page) {
        config(owner,library);
        return paginate("""
                SELECT d.id,d.file_name,d.review_state,d.source_version,d.indexed_version,d.review_note,
                    d.review_revision,d.status,d.priority
                FROM knowledge_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id
                WHERE b.owner_account_id=? AND b.id=? AND (?='' OR d.review_state=?)
                  AND strpos(lower(d.file_name),lower(?))>0
                ""","(d.review_state='PENDING') DESC, d.created_at DESC,d.id",page,
                (rs,n)->new Review(library,rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),
                        rs.getInt(4),rs.getObject(5,Integer.class),rs.getString(6),rs.getObject(7,UUID.class),
                        rs.getString(8),rs.getInt(9)),owner,library,clean(state),clean(state),clean(q));
    }

    /** 对当前版本审核，任何并发替换、发布或重复提交均需刷新。 */
    @Override @Transactional
    public void decide(UUID owner,Decision input) {
        var library=input.knowledgeBaseId();
        if(db.queryForList("SELECT id FROM knowledge_base WHERE id=? AND owner_account_id=? FOR UPDATE",
                UUID.class,library,owner).isEmpty()) throw KnowledgeApiException.missingLibrary();
        var state=db.queryForList("""
                SELECT review_state FROM knowledge_document WHERE knowledge_base_id=? AND id=? AND review_revision=? FOR UPDATE
                """,String.class,library,input.documentId(),input.revision()).stream().findFirst()
                .orElseThrow(()->CONFLICT.error("文档或审核状态已变化，请刷新"));
        String note=clean(input.note());
        String next=switch(clean(input.action())) {
            case "APPROVE" -> state.equals("PENDING")?"APPROVED":null;
            case "SUBMIT" -> Set.of("DRAFT","REJECTED").contains(state)?"PENDING":null;
            case "REJECT" -> state.equals("PENDING")&&!note.isBlank()?"REJECTED":null;
            case "ARCHIVE" -> state.equals("PUBLISHED")?"ARCHIVED":null;
            case "REOPEN" -> state.equals("ARCHIVED")?"DRAFT":null;
            default -> null;
        };
        if(next==null) throw CONFLICT.error("不支持该状态变更，驳回时须填写原因");
        boolean start=next.equals("APPROVED"), archive=next.equals("ARCHIVED");
        if(start) policy.require(owner,"kb:rebuild");
        db.update("""
                UPDATE knowledge_document SET review_state=?,review_note=?,search_revision=gen_random_uuid(),
                  approved_version=CASE WHEN ? THEN source_version ELSE NULL END,
                  paused=?,claim_id=NULL,lease_until=NULL,attempt_count=0,
                  status=CASE WHEN ? THEN CASE WHEN indexed_at IS NULL THEN 'FAILED' ELSE 'READY' END ELSE 'PENDING' END,
                  indexed_version=CASE WHEN review_state='ARCHIVED' THEN NULL ELSE indexed_version END,
                  indexed_at=CASE WHEN review_state='ARCHIVED' THEN NULL ELSE indexed_at END,
                  next_attempt_at=now(),index_progress_at=now(),index_stage=NULL,index_total_chunks=NULL,
                  index_processed_chunks=0,last_error=NULL
                WHERE id=? AND knowledge_base_id=?
                """,next,note,start,!start,archive,input.documentId(),library);
        touch(library,owner);
        policy.audit(owner,"文档审核",input.documentId().toString(),state+" → "+next);
    }

    private void touch(UUID library,UUID owner) {
        db.update("UPDATE knowledge_base SET updated_at=now(), search_revision=gen_random_uuid() WHERE id=? AND owner_account_id=?",
                library,owner);
    }

    /** 调整本人未完成任务的优先级，不抢占其他账号的名额。 */
    @Override @Transactional
    public void priority(UUID owner,Priority input) {
        if (input.priority()<-5 || input.priority()>5) throw INVALID.error("优先级范围为 -5 至 5");
        String table=switch(clean(input.kind())) {
            case "DOCUMENT" -> "knowledge_document";
            case "REBUILD" -> "knowledge_rebuild";
            default -> throw INVALID.error("任务类别无效");
        };
        if (db.update("UPDATE "+table+" t SET priority=? FROM knowledge_base k WHERE k.id=t.knowledge_base_id "
                +"AND k.owner_account_id=? AND t.id=? AND t.status='PENDING' AND NOT t.paused",input.priority(),owner,input.id())==0)
            throw CONFLICT.error("仅能调整排队中的任务");
        policy.audit(owner,"调整任务优先级",input.id().toString(),Integer.toString(input.priority()));
    }

    /** 查询布局和清理期限。 */
    @Override
    public Preferences preferences(UUID owner) {
        return db.query("SELECT retention_days,layout::text FROM kb_workspace_setting WHERE owner_id=?",
                (rs,n)->new Preferences(rs.getInt(1),rs.getString(2)),owner).stream().findFirst().orElse(new Preferences(30,"{}"));
    }

    /** 保存大小受限的 JSON 对象。 */
    @Override
    public void save(UUID owner,Preferences input) {
        if(input.retentionDays()<1 || input.retentionDays()>365) throw INVALID.error("保留期限应为 1 到 365 天");
        try {
            if(input.layout()==null || input.layout().length()>8192 || input.layout().contains("\\u0000")
                    || !json.readTree(input.layout()).isObject()) throw new IllegalArgumentException();
        } catch(RuntimeException ex){throw INVALID.error("布局格式无效或超过大小上限");}
        db.update("""
                INSERT INTO kb_workspace_setting(owner_id,retention_days,layout) VALUES (?,?,?::jsonb)
                ON CONFLICT(owner_id) DO UPDATE SET retention_days=excluded.retention_days,layout=excluded.layout
                """,owner,input.retentionDays(),input.layout());
    }

    /** 合并当前账号有权查看的资源，统一在数据库内筛选和分页。 */
    @Override
    public PageResult<Found> find(UUID owner,String q,String kind,PageQuery page) {
        if(clean(q).isBlank()) throw INVALID.error("请输入关键词");
        var access=policy.permissions(owner);
        String sql="""
                WITH p AS (SELECT ?::uuid AS owner,lower(?::text) AS term), targets AS (
                  SELECT 'LIBRARY' AS kind,id,id AS library,NULL::uuid AS document,name AS label,NULL::text AS excerpt,NULL::int AS version
                    FROM knowledge_base,p WHERE owner_account_id=p.owner AND ?
                  UNION ALL SELECT 'APPLICATION',id,NULL,NULL,name,NULL,NULL FROM knowledge_application,p WHERE owner_account_id=p.owner AND ?
                  UNION ALL SELECT 'FILE',id,NULL,NULL,file_name,NULL,NULL FROM knowledge_file,p WHERE owner_account_id=p.owner AND ?
                  UNION ALL SELECT 'DOCUMENT',d.id,b.id,d.id,d.file_name,NULL,NULL FROM knowledge_document d JOIN knowledge_base b
                    ON b.id=d.knowledge_base_id,p WHERE b.owner_account_id=p.owner AND ?
                  UNION ALL SELECT 'CHUNK',c.id,b.id,d.id,d.file_name,
                    substring(c.content FROM greatest(1,strpos(lower(c.content),p.term)-36) FOR 135),d.indexed_version
                    FROM knowledge_document_chunk c JOIN knowledge_effective_document d ON d.id=c.document_id
                    JOIN knowledge_base b ON b.id=d.knowledge_base_id,p
                    WHERE b.owner_account_id=p.owner AND ? AND NOT c.disabled AND d.indexed_at IS NOT NULL
                       AND strpos(lower(c.content),p.term)>0
                )
                SELECT kind,id,library,document,label,excerpt,version FROM targets,p
                WHERE (?='' OR kind=?) AND (excerpt IS NOT NULL OR strpos(lower(label),p.term)>0)
                """;
        boolean doc=access.contains("document:read");
        return paginate(sql,"excerpt IS NOT NULL, label,kind,id",page,
                (rs,n)->new Found(rs.getString(1),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),
                        rs.getObject(4,UUID.class),rs.getString(5),rs.getString(6),rs.getObject(7,Integer.class)),owner,clean(q),
                access.contains("kb:list"),access.contains("application:manage"),doc,doc&&access.contains("kb:list"),
                doc&&access.contains("chunk:read")&&access.contains("kb:list"),clean(kind),clean(kind));
    }

    /** 返回已发布历史原件或当前原件，严格限制版本归属。 */
    @Override
    public Original original(UUID owner,UUID library,UUID document,int version) {
        config(owner,library);
        record ObjectRef(UUID id,UUID legacy,String bucket,String name,long size) {}
        var object=db.query("""
                WITH f AS (SELECT f.* FROM knowledge_file f JOIN knowledge_document d ON d.file_id=f.id
                    JOIN knowledge_base b ON b.id=d.knowledge_base_id
                    WHERE b.owner_account_id=? AND f.owner_account_id=? AND b.id=? AND d.id=?)
                SELECT coalesce(object_id,id),legacy_knowledge_base_id,storage_bucket,file_name,size_bytes
                  FROM f WHERE current_version=?
                UNION ALL SELECT v.object_id,v.legacy_knowledge_base_id,v.storage_bucket,v.file_name,v.size_bytes
                  FROM knowledge_file_version v JOIN f ON f.id=v.file_id WHERE v.version=?
                """,(rs,n)->new ObjectRef(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                rs.getString(3),rs.getString(4),rs.getLong(5)),owner,owner,library,document,version,version)
                .stream().findFirst().orElseThrow(()->MISSING.error("指定版本的原件不存在"));
        try {
            return new Original(object.name(),object.size(),storage.openFile(owner,object.id(),object.legacy(),object.bucket()));
        } catch(IOException ex) {throw UNAVAILABLE.error("无法读取指定版本的原件");}
    }

    /** 查询自己的回收记录。 */
    @Override
    public PageResult<BinItem> list(UUID owner,String kind,String q,PageQuery page) {
        return paginate("""
                SELECT id,kind,target_id,name,bytes,created_at,expires_at FROM kb_trash WHERE owner_id=?
                  AND (?='' OR kind=?) AND strpos(lower(name),lower(?))>0
                ""","created_at DESC,id",page,(rs,n)->new BinItem(rs.getObject(1,UUID.class),rs.getString(2),
                rs.getObject(3,UUID.class),rs.getString(4),rs.getLong(5),rs.getObject(6,OffsetDateTime.class),
                rs.getObject(7,OffsetDateTime.class)),owner,clean(kind),clean(kind),clean(q));
    }

    private static List<UUID> ids(List<UUID> ids) {
        if(ids==null||ids.isEmpty()||ids.size()>100||ids.stream().anyMatch(Objects::isNull))
            throw INVALID.error("请指定 1 到 100 项资源");
        return ids.stream().distinct().sorted().toList();
    }

    /** 只允许本人回收，任何一项无权限或状态冲突均回滚。 */
    @Override @Transactional
    public void move(UUID owner,Move input) {
        var kind=clean(input.kind());
        if(!Set.of("FILE","LIBRARY","DOCUMENT").contains(kind)) throw INVALID.error("请选择回收类别");
        policy.require(owner,kind.equals("LIBRARY")?"kb:delete":"document:delete");
        int days=preferences(owner).retentionDays();
        for(var id:ids(input.ids())) {
            bin.move(owner,kind,input.knowledgeBaseId(),id,days);
            policy.audit(owner,"移入回收站",id.toString(),kind);
        }
    }

    /** 按资源依赖顺序恢复，显式确认清理时才释放原件。 */
    @Override @Transactional
    public void resolve(UUID owner,Resolve input) {
        boolean restoring="RESTORE".equals(input.action());
        if(!restoring && !"PURGE".equals(input.action())) throw INVALID.error("请指定回收站操作");
        var entries=ids(input.entryIds()).stream().map(id->bin.lock(owner,id))
                .sorted(Comparator.comparingInt(item->switch(item.kind()){
                    case "FILE" -> restoring?0:2;
                    case "DOCUMENT" -> restoring?2:0;
                    default -> 1;
                })).toList();
        for(var item:entries) {
            if(restoring) {
                policy.require(owner,item.kind().equals("LIBRARY")?"kb:create":"document:upload");
                if(item.kind().equals("LIBRARY")) policy.require(owner,"document:upload");
                bin.restore(owner,item);
            } else {
                policy.require(owner,item.kind().equals("LIBRARY")?"kb:delete":"document:delete");
                bin.purge(owner,item);
            }
            policy.audit(owner,restoring?"恢复回收项":"彻底清除",item.id().toString(),item.kind());
        }
    }
}
