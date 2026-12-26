package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.ApplicationControls.*;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy.Permission;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingClient;
import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingException;
import com.serliunx.langchain.knowledge.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.OffsetDateTime;
import java.util.*;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 在现有应用授权、账号额度和文档队列内执行批量导入、变化同步与健康探测。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
class OpenLibraryServiceImpl implements OpenLibraryService {
    private final ApplicationService applications;
    private final KnowledgeOpenApiService open;
    private final KnowledgeEmbeddingClient embeddings;
    private final AccessPolicyService policy;
    private final WorkloadService workload;
    private final ResourceUsageService quota;
    private final JdbcTemplate db;

    /** 先校验整个批次，文件入库和批次登记同事务，索引由原有工作线程领取。 */
    @Override
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Batch submit(ApplicationPrincipal app,UUID library,List<MultipartFile> files,Integer chunkSize,Integer overlap) {
        applications.requireKnowledgeBase(app,library,Permission.UPLOAD);
        if (files==null || files.isEmpty() || files.size()>20 || files.stream().anyMatch(file->file==null || file.isEmpty()))
            throw INVALID.error("每批需要 1 至 20 个非空文件");
        var records=files.stream().map(f->open.upload(app,library,f.getOriginalFilename(),f.getSize(),f,
                chunkSize,overlap,null)).toList();
        UUID id=UUID.randomUUID();
        db.update("INSERT INTO kb_app_import(id,app_id,library_id,document_ids) VALUES(?,?,?,?)",id,app.appId(),library,
                records.stream().map(item->item.id()).toArray(UUID[]::new));
        return new Batch(id,library,records);
    }

    /** 仅返回当前仍在授权范围内的完整原批次。 */
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Batch progress(ApplicationPrincipal app,UUID library,UUID importId) {
        applications.requireKnowledgeBase(app,library,Permission.READ_DOCUMENTS);
        var ids=db.query("""
                SELECT document_ids FROM kb_app_import WHERE id=? AND app_id=? AND library_id=?
                """,(rs,n)->List.of((UUID[])rs.getArray(1).getArray()),importId,app.appId(),library)
                .stream().findFirst().orElseThrow(()->MISSING.error("导入批次不存在或已过期"));
        return new Batch(importId,library,ids.stream().map(id->open.findDocument(app,library,id)).toList());
    }

    /** 与授权校验共享数据库快照，游标只在已提交记录中推进。 */
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Feed changes(ApplicationPrincipal app,UUID library,Long cursor,int size) {
        applications.requireKnowledgeBase(app,library,Permission.READ_DOCUMENTS);
        if (size<1 || size>100) throw INVALID.error("每次获取 1 至 100 条变更");
        var checkpoint=db.query("""
                SELECT position,expired_through FROM kb_change_position WHERE library_id=?
                """,(rs,n)->new long[]{rs.getLong(1),rs.getLong(2)},library)
                .stream().findFirst().orElseGet(()->new long[]{0,0});
        long end=checkpoint[0];
        if (cursor==null) return new Feed(List.of(),end,false);
        if (cursor<0 || cursor>end) throw INVALID.error("请使用本库返回的有效游标");
        if (cursor<checkpoint[1]) throw CONFLICT.error("变更游标已过期，请获取当前游标并重新全量同步");
        var rows=db.query("""
                SELECT position,document_id,kind,changed_at FROM kb_document_change
                  WHERE library_id=? AND position>? AND kb_app_visible(?,library_id,document_id)
                  ORDER BY position LIMIT ?
                """,(rs,n)->new Change(rs.getLong(1),rs.getObject(2,UUID.class),rs.getString(3),
                        rs.getObject(4,OffsetDateTime.class)),library,cursor,app.appId(),size+1);
        if (rows.size()<=size) return new Feed(rows,end,false);
        return new Feed(rows.subList(0,size),rows.get(size-1).cursor(),true);
    }

    /** 默认只查询元数据，主动探测要求检索能力并占用一次账号检索和并发额度。 */
    @Override
    public Health health(ApplicationPrincipal app,UUID library,boolean probe) {
        applications.requireKnowledgeBase(app,library,Permission.READ_DOCUMENTS);
        Boolean model=null;
        if (probe) {
            applications.requireKnowledgeBase(app,library,Permission.SEARCH);
            policy.require(app.ownerAccountId(),"open:search");
            var profile=open.find(app,library).indexSettings().embeddingProfile();
            model=workload.search(app.ownerAccountId(),()->{
                quota.search(app.ownerAccountId());
                try {
                    return embeddings.embed(profile,List.of("知识库健康检查")).size()==1;
                } catch (KnowledgeEmbeddingException unavailable) {
                    return false;
                }
            });
        }
        applications.requireKnowledgeBase(app,library,Permission.READ_DOCUMENTS);
        Boolean result=model;
        return db.queryForObject("""
                SELECT EXISTS(SELECT FROM pg_extension WHERE extname='vector'),
                  count(*) FILTER (WHERE d.indexed_at IS NOT NULL AND e.id IS NOT NULL),
                  count(*) FILTER (WHERE d.status IN ('PENDING','PROCESSING')),
                  count(*) FILTER (WHERE d.status='FAILED')
                  FROM knowledge_document d LEFT JOIN knowledge_effective_document e ON e.id=d.id
                  WHERE d.knowledge_base_id=? AND kb_app_visible(?,d.knowledge_base_id,d.id)
                """,(rs,n)->new Health(rs.getBoolean(1),result,rs.getLong(2),rs.getLong(3),rs.getLong(4),"v1"),
                library,app.appId());
    }

    /** 按批回收 32 天前的旧变更和导入引用，保留每个知识库游标有效下界。 */
    @Scheduled(fixedDelayString="PT15M",initialDelayString="PT10M")
    @Transactional
    public void expire() {
        db.update("""
                WITH removed AS (
                  DELETE FROM kb_document_change WHERE (library_id,position) IN (
                    SELECT library_id,position FROM kb_document_change WHERE changed_at<now()-interval '32 days'
                    ORDER BY changed_at LIMIT 5000 FOR UPDATE SKIP LOCKED)
                  RETURNING library_id,position)
                UPDATE kb_change_position p SET expired_through=greatest(p.expired_through,x.n)
                  FROM (SELECT library_id,max(position) n FROM removed GROUP BY library_id) x
                 WHERE p.library_id=x.library_id
                """);
        db.update("DELETE FROM kb_app_import WHERE created_at<now()-interval '32 days'");
    }
}
