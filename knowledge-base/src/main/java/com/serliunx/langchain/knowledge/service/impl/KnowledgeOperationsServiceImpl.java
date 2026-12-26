package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.KnowledgeOperations.*;
import com.serliunx.langchain.knowledge.metrics.EmbeddingRate;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.KnowledgeOperationsService;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.IOException;
import java.time.*;
import java.util.*;
import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 汇总知识库运维指标，按账号核查物理存储与版本记录，在删除前复查对象归属。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class KnowledgeOperationsServiceImpl implements KnowledgeOperationsService {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final KnowledgeDocumentStorage storage;
    private final AccessPolicyService access;
    private final TransactionTemplate tx;
    private final EmbeddingRate rate;
    @Value("${jarvis.knowledge.search-cache.key-prefix}")
    private String prefix;

    private Cache cache() {
        if(prefix.isBlank() || prefix.matches(".*[?*\\[\\]].*")) return new Cache(false,0,0,false);
        try(var it=redis.scan(ScanOptions.scanOptions().match(prefix+"*").count(200).build())){
            List<String> keys=new ArrayList<>();
            while(it.hasNext() && keys.size()<500) keys.add(it.next());
            var lengths=redis.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) conn->{
                for(String key:keys) conn.stringCommands().strLen(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return null;
            });
            long bytes=lengths.stream().filter(Number.class::isInstance).mapToLong(n->((Number)n).longValue()).sum();
            return new Cache(true,keys.size(),bytes,it.hasNext());
        }catch(RuntimeException e){return new Cache(false,0,0,false);}
    }

    private long value(String sql) {return db.queryForObject(sql,Long.class);}

    /** 管理员仅能看到集群统计和热门库标识，不读取其他用户的文档和问题。 */
    @Override
    public Stats stats(UUID owner) {
        access.require(owner,"system:admin");
        var indexes=db.query("""
                SELECT ci.relname,m.amname,coalesce(s.idx_scan,0),pg_relation_size(i.indexrelid),i.indisvalid AND i.indisready
                FROM pg_index i JOIN pg_class ci ON ci.oid=i.indexrelid JOIN pg_am m ON m.oid=ci.relam
                LEFT JOIN pg_stat_user_indexes s ON s.indexrelid=i.indexrelid
                WHERE i.indrelid='knowledge_document_chunk'::regclass AND m.amname IN ('hnsw','ivfflat')
                ORDER BY ci.relname
                """,(rs,n)->new VectorIndex(rs.getString(1),rs.getString(2),rs.getLong(3),rs.getLong(4),rs.getBoolean(5)));
        var top=db.query("""
                SELECT knowledge_base_id,sum(searches) FROM knowledge_search_activity WHERE bucket_date>=current_date-6
                GROUP BY knowledge_base_id ORDER BY 2 DESC,1 LIMIT 10
                """,(rs,n)->new Hot(rs.getObject(1,UUID.class),rs.getLong(2)));
        long chunks=value("SELECT coalesce(sum(chunks),0) FROM kb_publish_event WHERE published_at>=now()-interval '5 minutes'");
        return new Stats(rate.rate(),chunks,chunks/300.0,
                value("SELECT count(*) FROM kb_work_item WHERE state='PENDING'"),
                value("SELECT count(*) FROM sys_index_occupancy WHERE lease_until>now()"),
                value("SELECT count(*) FROM sys_index_occupancy WHERE lease_until<=now()"),
                value("SELECT pg_total_relation_size('knowledge_document_chunk')"),
                db.queryForObject("SELECT extversion FROM pg_extension WHERE extname='vector'",String.class),
                indexes,cache(),top);
    }

    private record Ref(UUID id,UUID legacy,String bucket,String name,long bytes) {}
    private record Problem(Ref reference,String kind) {}

    private static final String OWNED = """
            SELECT coalesce(object_id,id) AS oid,legacy_knowledge_base_id AS legacy,storage_bucket AS bucket,file_name AS name,size_bytes
              FROM knowledge_file WHERE owner_account_id=?
            UNION ALL SELECT v.object_id,v.legacy_knowledge_base_id,v.storage_bucket,v.file_name,v.size_bytes
              FROM knowledge_file_version v JOIN knowledge_file f ON f.id=v.file_id WHERE f.owner_account_id=?
            UNION ALL SELECT coalesce((r.body->>'object_id')::uuid,(r.body->>'id')::uuid),
              (r.body->>'legacy_knowledge_base_id')::uuid,r.body->>'storage_bucket',
              r.body->>'file_name',(r.body->>'size_bytes')::bigint
              FROM kb_trash_record r JOIN kb_trash t ON t.id=r.entry_id
              WHERE t.owner_id=? AND r.relation_name IN ('knowledge_file','knowledge_file_version')
            """;

    private Set<UUID> known(UUID owner) {
        return new HashSet<>(db.queryForList("SELECT oid FROM ("+OWNED+") current_objects UNION "
                +"SELECT object_id FROM sys_upload_reservation WHERE account_id=?",UUID.class,owner,owner,owner,owner));
    }

    /** 先完成物理核查，再用短事务更新结果；网络失败不将对象误报为丢失。 */
    @Override
    public Scan scan(UUID owner) {
        var registered=db.query("SELECT DISTINCT ON (oid) * FROM ("+OWNED+") live ORDER BY oid LIMIT 1001",
                (rs,i)->new Ref(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),
                        rs.getLong(5)),owner,owner,owner);
        int count=Math.min(registered.size(),1000);
        var missing=new ArrayList<Problem>();
        List<KnowledgeDocumentStorage.Stored> objects;
        try {
            for(var r:registered.subList(0,count)){
                long size=storage.inspect(owner,r.id(),r.legacy(),r.bucket());
                if(size!=r.bytes())missing.add(new Problem(r,size<0?"MISSING":"SIZE"));
            }
            objects=storage.objects(owner,10001);
        } catch(IOException|software.amazon.awssdk.core.exception.SdkException e) {
            throw UNAVAILABLE.error("存储核查中断，已保留上一次结果");
        }
        var known=known(owner);
        for(var object:objects){
            if(!known.contains(object.id()) && object.modified().isBefore(Instant.now().minus(Duration.ofDays(1))))
                missing.add(new Problem(new Ref(object.id(),null,object.bucket(),null,0),"ORPHAN"));
        }
        tx.executeWithoutResult(t->{
            db.queryForObject("SELECT id FROM account WHERE id=? FOR UPDATE",UUID.class,owner);
            db.update("DELETE FROM kb_object_check WHERE owner_id=?",owner);
            db.batchUpdate("""
                    INSERT INTO kb_object_check(owner_id,object_id,bucket,legacy_id,issue,file_name)
                    VALUES (?,?,?,?,?,?) ON CONFLICT DO NOTHING
                    """,missing,100,(s,p)->{
                var r=p.reference();
                s.setObject(1,owner);s.setObject(2,r.id());s.setString(3,r.bucket());
                s.setObject(4,r.legacy());s.setString(5,p.kind());s.setString(6,r.name());
            });
            access.audit(owner,"核查原件存储",owner.toString(),"登记对象 "+count+"，发现差异 "+missing.size());
        });
        return new Scan(count,objects.size(),missing.size(),registered.size()>count||objects.size()>10000);
    }

    /** 按问题类别筛选，查询账号上次核对结果。 */
    @Override
    public PageResult<Issue> issues(UUID owner,String issue,PageQuery page) {
        String term=Objects.toString(issue,"");
        String where=" FROM kb_object_check WHERE owner_id=? AND (?='' OR issue=?)";
        long total=db.queryForObject("SELECT count(*)"+where,Long.class,owner,term,term);
        var rows=db.query("SELECT id,object_id,bucket,issue,detected_at,file_name"+where+" ORDER BY detected_at DESC,id LIMIT ? OFFSET ?",
                (rs,n)->new Issue(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                rs.getString(3)==null?"本地":"S3",rs.getString(4),rs.getObject(5,OffsetDateTime.class),rs.getString(6)),
                owner,term,term,page.size(),(long)(page.page()-1)*page.size());
        return new PageResult<>(rows,page.page(),page.size(),total);
    }

    /** 仅清理本账号空间内已确认且未被引用的规范对象。 */
    @Override @Transactional
    public void clean(UUID owner,Clean input) {
        var rows=db.queryForList("""
                SELECT bucket FROM kb_object_check WHERE owner_id=? AND id=? AND object_id=? AND issue='ORPHAN'
                AND detected_at>now()-interval '1 day' FOR UPDATE
                """,owner,input.id(),input.objectId());
        if(rows.isEmpty()) throw MISSING.error("未找到可清理的对象，请重新核查");
        if(known(owner).contains(input.objectId())) throw CONFLICT.error("对象已被使用，请重新核查");
        storage.deleteFileAfterCommit(owner,input.objectId(),null,(String)rows.getFirst().get("bucket"));
        db.update("DELETE FROM kb_object_check WHERE id=? AND owner_id=?",input.id(),owner);
        access.audit(owner,"清理孤立对象",input.objectId().toString(),"已提交");
    }
}
