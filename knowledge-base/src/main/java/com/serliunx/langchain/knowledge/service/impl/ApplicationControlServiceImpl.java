package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.ApplicationControls.*;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy;
import com.serliunx.langchain.knowledge.service.ApplicationControlService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.time.OffsetDateTime;
import java.util.*;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 按所属账号管理附加密钥、应用安全策略、脱敏跟踪与回调重试。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
class ApplicationControlServiceImpl implements ApplicationControlService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final AccessPolicyService policy;

    private void lock(UUID owner, UUID app) {
        if (app==null || db.queryForList("""
                SELECT id FROM knowledge_application WHERE owner_account_id=? AND id=? FOR UPDATE
                """,UUID.class,owner,app).isEmpty()) throw MISSING.error("应用不存在");
    }

    /** 限定所属账号读取配置，忽略已经解除引用的文档，保留显式空范围。 */
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Settings settings(UUID owner, UUID app) {
        var scopes=db.query("""
                SELECT s.library_id, ARRAY(SELECT id FROM knowledge_document WHERE knowledge_base_id=s.library_id
                    AND id=ANY(s.document_ids) ORDER BY id)
                FROM kb_app_scope s JOIN knowledge_application a ON a.id=s.app_id
                WHERE s.app_id=? AND a.owner_account_id=? ORDER BY s.library_id
                """,(rs,n)->new Scope(rs.getObject(1,UUID.class),List.of((UUID[])rs.getArray(2).getArray())),app,owner);
        return db.query("""
                SELECT ARRAY(SELECT ip::text FROM unnest(allowed_networks) ip), app_strategy::text
                FROM knowledge_application WHERE owner_account_id=? AND id=?
                """,(rs,n)->new Settings(app,List.of((String[])rs.getArray(1).getArray()),
                rs.getString(2)==null?null:json.readValue(rs.getString(2),KnowledgeSearchStrategy.class),scopes),owner,app)
                .stream().findFirst().orElseThrow(()->MISSING.error("应用不存在"));
    }

    private static String network(String input) {
        if (input!=null && input.length()<=64 && input.matches("[a-fA-F0-9.:]+(/[0-9]{1,3})?")) {
            var parts=input.split("/");
            try {
                // 仅解析数值地址，不执行 DNS 查询。规范化 IPv4、IPv6 后再交给数据库比较掩码。
                var ip=InetAddress.ofLiteral(parts[0]);
                int max=ip.getAddress().length*8;
                int mask=parts.length==1?max:Integer.parseInt(parts[1]);
                if (mask<=max) return ip.getHostAddress()+"/"+mask;
            } catch (IllegalArgumentException ignored) {
                // 与非法前缀长度返回相同的错误。
            }
        }
        throw INVALID.error("请填写有效 IP 或 CIDR 网段");
    }

    /** 同步验证应用绑定与文档归属，禁止将未绑定知识库写入访问范围。 */
    @Override
    @Transactional
    public Settings save(UUID owner, Settings input) {
        UUID app=input.appId();
        lock(owner,app);
        if (input.networks()==null || input.networks().size()>64 || input.scopes()==null)
            throw INVALID.error("需要提供来源地址列表（最多 64 项）和文档范围列表");
        var addresses=input.networks().stream().map(ApplicationControlServiceImpl::network).distinct().toList();
        if (input.strategy()!=null) KnowledgeSearchStrategy.DEFAULT.resolve(input.strategy(),null);
        db.update("""
                UPDATE knowledge_application SET allowed_networks=?::text[]::inet[], app_strategy=?::jsonb
                WHERE owner_account_id=? AND id=?
                """,addresses.toArray(String[]::new),input.strategy()==null?null:json.writeValueAsString(input.strategy()),owner,app);
        db.update("DELETE FROM kb_app_scope WHERE app_id=?",app);
        var libraries=new HashSet<UUID>();
        for (var scope:input.scopes()) {
            if (scope==null || scope.knowledgeBaseId()==null || !libraries.add(scope.knowledgeBaseId())
                || scope.documentIds()==null || scope.documentIds().stream().anyMatch(Objects::isNull))
                throw INVALID.error("每个知识库只能提供一个有效的文档范围");
            var docs=scope.documentIds().stream().distinct().sorted().toArray(UUID[]::new);
            int changed=db.update("""
                    INSERT INTO kb_app_scope(app_id,library_id,document_ids)
                    SELECT ?,b.id,?::uuid[] FROM knowledge_base b JOIN knowledge_application_grant g
                      ON g.knowledge_base_id=b.id AND g.application_id=?
                    WHERE b.owner_account_id=? AND b.id=? AND (SELECT count(*) FROM knowledge_document d
                        WHERE d.knowledge_base_id=b.id AND d.id=ANY(?::uuid[]))=?
                    """,app,docs,app,owner,scope.knowledgeBaseId(),docs,docs.length);
            if (changed!=1) throw INVALID.error("知识库或文档已变化，请重新读取已绑定的文档");
        }
        policy.audit(owner,"更新应用访问策略",app.toString(),"来源范围 "+addresses.size()+" 项，文档限制 "+libraries.size()+" 个知识库");
        return settings(owner,app);
    }

    /** 仅列出附加密钥的非敏感元数据。 */
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageResult<Key> keys(UUID owner,UUID app,PageQuery page) {
        String from=" FROM kb_app_key k JOIN knowledge_application a ON a.id=k.app_id WHERE a.owner_account_id=? AND a.id=?";
        long total=db.queryForObject("SELECT count(*)"+from,Long.class,owner,app);
        var rows=db.query("SELECT k.id,k.name,k.created_at,k.expires_at"+from+" ORDER BY k.created_at DESC,k.id LIMIT ? OFFSET ?",
                (rs,n)->new Key(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class),
                        rs.getObject(4,OffsetDateTime.class)),owner,app,page.size(),(page.page()-1L)*page.size());
        return new PageResult<>(rows,page.page(),page.size(),total);
    }

    /** 应用锁下签发凭据，记录用途与到期时间，不保存明文。 */
    @Override
    @Transactional
    public Issued issue(UUID owner, Issue input) {
        lock(owner,input.appId());
        String name=Objects.toString(input.name(),"").strip();
        if (name.isEmpty() || name.length()>60 || name.indexOf(0)>=0 || input.expiresAt()!=null
                && !input.expiresAt().isAfter(OffsetDateTime.now())) throw INVALID.error("请输入有效用途和未来的到期时间");
        if (db.queryForObject("SELECT count(*) FROM kb_app_key WHERE app_id=?",Integer.class,input.appId())>=10)
            throw CONFLICT.error("每个应用最多保留 10 个附加密钥");
        String key=ApplicationServiceImpl.generateKey();
        UUID id=db.query("""
                INSERT INTO kb_app_key(app_id,name,digest,expires_at) VALUES (?,?,?,?)
                ON CONFLICT DO NOTHING RETURNING id
                """,(rs,n)->rs.getObject(1,UUID.class),input.appId(),name,ApplicationServiceImpl.digest(key),input.expiresAt())
                .stream().findFirst().orElseThrow(()->CONFLICT.error("密钥用途重复"));
        policy.audit(owner,"创建应用附加密钥",input.appId().toString(),"密钥标识 "+id);
        return new Issued(id,key);
    }

    /** 在应用锁下撤销单个附加密钥。 */
    @Override
    @Transactional
    public void revoke(UUID owner,UUID app,UUID key) {
        lock(owner,app);
        if (db.update("DELETE FROM kb_app_key WHERE app_id=? AND id=?",app,key)==0)
            throw MISSING.error("密钥不存在");
        policy.audit(owner,"撤销应用附加密钥",app.toString(),"密钥标识 "+key);
    }

    /** 查询完整请求、关联的批量检索子标识及脱敏耗时。 */
    @Override
    public Trace trace(UUID owner,UUID app,UUID requestId) {
        return db.query("""
                SELECT * FROM knowledge_application_call WHERE owner_account_id=? AND application_id=?
                    AND (id=? OR request_ids @> ARRAY[?]::uuid[])
                """,(rs,n)->new Trace(rs.getObject("id",UUID.class),app,rs.getObject("credential_id",UUID.class),
                rs.getString("operation"),rs.getInt("http_status"),rs.getBoolean("success"),rs.getLong("elapsed_ms"),
                List.of((UUID[])rs.getArray("request_ids").getArray()),List.of(json.readValue(rs.getString("stages"),Stage[].class)),
                rs.getObject("created_at",OffsetDateTime.class)),owner,app,requestId,requestId)
                .stream().findFirst().orElseThrow(()->MISSING.error("没有找到该请求，请检查应用和记录保留期"));
    }

    /** 分页查看属于本应用和当前订阅的事件。 */
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageResult<Delivery> deliveries(UUID owner,UUID app,Boolean delivered,PageQuery page) {
        String from="""
                 FROM knowledge_application_delivery d
                 JOIN knowledge_application_webhook h ON h.id=d.subscription_id
                 JOIN knowledge_application a ON a.id=h.application_id
                 WHERE a.owner_account_id=? AND a.id=? AND (?::boolean IS NULL OR d.delivered=?)
                """;
        long total=db.queryForObject("SELECT count(*) "+from,Long.class,owner,app,delivered,delivered);
        var rows=db.query("SELECT d.* "+from+" ORDER BY d.created_at DESC,d.id LIMIT ? OFFSET ?",(rs,n)->
                new Delivery(rs.getObject("id",UUID.class),rs.getString("event"),rs.getObject("knowledge_base_id",UUID.class),
                    rs.getObject("document_id",UUID.class),rs.getInt("attempts"),rs.getBoolean("delivered"),
                    rs.getString("error"),rs.getObject("created_at",OffsetDateTime.class),
                    rs.getObject("last_attempt_at",OffsetDateTime.class),rs.getObject("next_attempt_at",OffsetDateTime.class)),
                owner,app,delivered,delivered,page.size(),(page.page()-1L)*page.size());
        return new PageResult<>(rows,page.page(),page.size(),total);
    }

    /** 保留原事件标识，投递前由发送器再次校验当前配置与授权。 */
    @Override
    @Transactional
    public void retry(UUID owner,Retry input) {
        lock(owner,input.appId());
        int changes=db.update("""
                UPDATE knowledge_application_delivery d SET attempts=0,next_attempt_at=now(),error=null
                FROM knowledge_application_webhook h
                WHERE h.id=d.subscription_id AND h.application_id=? AND d.id=?
                    AND d.claim_id IS NULL AND NOT d.delivered AND d.attempts>0
                """,input.appId(),input.deliveryId());
        if (changes!=1) throw CONFLICT.error("仅可重试当前订阅中未在发送的失败事件");
        policy.audit(owner,"手动重试应用回调",input.appId().toString(),"事件标识 "+input.deliveryId());
    }
}
