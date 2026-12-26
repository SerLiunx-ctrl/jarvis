package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.LibrarySharingService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.serliunx.langchain.knowledge.service.CollaborationCode.*;
import static com.serliunx.langchain.knowledge.service.impl.CollaborationQueries.*;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.knowledge.entity.CollaborationLinkEntity;
import com.serliunx.langchain.knowledge.mapper.CollaborationLinkMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;

/**
 * 在发布者当前权限下提供目录、订阅、有限次数的匿名只读链接和受控正文。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
class LibrarySharingServiceImpl implements LibrarySharingService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final CollaborationQueries scopes;
    private final AccessPolicyService policy;
    private final PasswordEncoder encoder;
    private final CollaborationLinkMapper links;
    private final TransactionTemplate transaction;

    /** 设置知识库在广场的可见范围。 */
    @Override
    @Transactional
    public void publish(UUID actor, Publication input) {
        var id=input.knowledgeBaseId();
        scopes.access(actor,id,OWNER);
        if (input.visibility()==null || !Set.of("PRIVATE","LISTED","PUBLIC").contains(input.visibility())) {
            throw INVALID.error("发布范围无效");
        }
        db.update("""
                INSERT INTO collaboration_publication(knowledge_base_id,description,visibility)
                VALUES (?,?,?) ON CONFLICT(knowledge_base_id)
                DO UPDATE SET description=excluded.description,visibility=excluded.visibility,updated_at=now()
                """,id,term(input.description()),input.visibility());
        policy.audit(actor,"调整知识广场可见范围",id.toString(),input.visibility());
    }

    /** 查询知识广场与我的收藏订阅。 */
    @Override
    public PageResult<Card> catalog(UUID actor, String name, String filter, PageQuery query) {
        String where=switch (term(filter)) {
            case "","ALL" -> "true";
            case "FAVORITE" -> "f.favorite";
            case "SUBSCRIBED" -> "f.subscribed";
            case "UNREAD" -> "f.subscribed AND f.last_seen<p.updated_at";
            default -> throw INVALID.error("广场筛选条件无效");
        };
        return scopes.page(Card.class,query,"""
                p.knowledge_base_id,p.name,p.description,p.visibility,p.updated_at,coalesce(f.favorite,false) AS favorite,
                coalesce(f.subscribed,false) AS subscribed,coalesce(f.subscribed AND f.last_seen<p.updated_at,false) AS unread,
                (SELECT r.status FROM collaboration_request r WHERE r.account_id=s.actor
                 AND r.knowledge_base_id=p.knowledge_base_id ORDER BY created_at DESC LIMIT 1) AS request_status,
                coalesce(a.access_level,0) AS access_level
                ""","""
                FROM collaboration_catalog p CROSS JOIN (SELECT ?::uuid AS actor) s
                LEFT JOIN collaboration_follow f ON f.knowledge_base_id=p.knowledge_base_id AND f.account_id=s.actor
                LEFT JOIN collaboration_access a ON a.knowledge_base_id=p.knowledge_base_id AND a.account_id=s.actor
                WHERE (strpos(lower(p.name),lower(?))>0 OR strpos(lower(p.description),lower(?))>0) AND
                """ + where,"p.updated_at DESC,p.knowledge_base_id",actor,term(name),term(name));
    }

    /** 修改收藏订阅或标记已读。 */
    @Override
    @Transactional
    public void follow(UUID actor, Follow input) {
        int count=db.update("""
                INSERT INTO collaboration_follow AS f(knowledge_base_id,account_id,favorite,subscribed)
                SELECT knowledge_base_id,?,coalesce(?,false),coalesce(?,false)
                FROM collaboration_catalog WHERE knowledge_base_id=?
                ON CONFLICT(knowledge_base_id,account_id) DO UPDATE
                SET favorite=coalesce(?,f.favorite), subscribed=coalesce(?,f.subscribed),
                    last_seen=CASE WHEN ? OR (NOT f.subscribed AND excluded.subscribed) THEN now() ELSE f.last_seen END
                """,actor,input.favorite(),input.subscribed(),input.knowledgeBaseId(),input.favorite(),input.subscribed(),
                Boolean.TRUE.equals(input.markRead()));
        if (count!=1) throw MISSING.error("该知识库已从广场下架");
    }

    /** 签发只读分享链接。 */
    @Override
    @Transactional
    public Key issue(UUID actor, LinkInput input) {
        scopes.access(actor,input.knowledgeBaseId(),OWNER);
        OffsetDateTime now=OffsetDateTime.now();
        if (input.expiresAt()==null || !input.expiresAt().isAfter(now) || input.expiresAt().isAfter(now.plusYears(1))
                || input.maxViews()==null || input.maxViews()<1 || input.maxViews()>100000) {
            throw INVALID.error("请设置未来一年内的失效时间和1至100000次访问");
        }
        var link=new CollaborationLinkEntity();
        var secret=secret();
        link.setKnowledgeBaseId(input.knowledgeBaseId());
        link.setTokenHash(digest(secret));
        link.setMaxViews(input.maxViews());
        link.setExpiresAt(input.expiresAt());
        if (input.password()!=null && !input.password().isEmpty()) {
            if (input.password().isBlank() || input.password().codePointCount(0,input.password().length())<6
                    || !validPassword(input.password())) throw INVALID.error("分享口令至少6字符且最多72个UTF-8字节");
            link.setPasswordHash(encoder.encode(input.password()));
        }
        links.insert(link);
        policy.audit(actor,"创建只读分享",input.knowledgeBaseId().toString(),link.getId().toString());
        return new Key(link.getId(),secret);
    }

    /** 查询本人知识库的分享情况。 */
    @Override
    public PageResult<Link> links(UUID actor, UUID knowledgeBaseId, PageQuery query) {
        scopes.access(actor,knowledgeBaseId,OWNER);
        return scopes.page(Link.class,query,"id,password_hash IS NOT NULL AS protected_by_password,expires_at,max_views,views,created_at",
                "FROM collaboration_link WHERE knowledge_base_id=?","created_at DESC,id",knowledgeBaseId);
    }

    /** 撤销链接及全部阅读凭据。 */
    @Override
    @Transactional
    public void revokeLink(UUID actor, UUID linkId) {
        var link=links.selectOne(Wrappers.<CollaborationLinkEntity>lambdaQuery()
                .select(CollaborationLinkEntity::getKnowledgeBaseId).eq(CollaborationLinkEntity::getId,linkId));
        if (link==null) throw MISSING.error("分享链接不存在");
        scopes.access(actor,link.getKnowledgeBaseId(),OWNER);
        changed(links.delete(Wrappers.<CollaborationLinkEntity>lambdaQuery().eq(CollaborationLinkEntity::getId,linkId)
                .eq(CollaborationLinkEntity::getKnowledgeBaseId,link.getKnowledgeBaseId())));
        policy.audit(actor,"撤销只读分享",link.getKnowledgeBaseId().toString(),linkId.toString());
    }

    /** 公开浏览广场知识库。 */
    @Override
    public PageResult<Card> explore(String name, PageQuery query) {
        return scopes.page(Card.class,query,"""
                knowledge_base_id,name,description,visibility,updated_at,false AS favorite,false AS subscribed,
                false AS unread,null::text AS request_status,0 AS access_level
                ""","""
                FROM collaboration_catalog WHERE strpos(lower(name),lower(?))>0 OR strpos(lower(description),lower(?))>0
                ""","updated_at DESC,knowledge_base_id",term(name),term(name));
    }

    private record Audience(UUID library, String name, String ticket, OffsetDateTime deadline) {}

    /** 阅读公开内容或通过分享密钥访问。 */
    @Override
    public ReadPage content(Read input) {
        var page=new PageQuery(input.page()==null ? 1:input.page(),input.size()==null ? 20:input.size());
        String keyword=term(input.name());
        int choices=(input.knowledgeBaseId()==null ? 0:1)+(input.key()==null ? 0:1)+(input.ticket()==null ? 0:1);
        if (choices!=1) throw INVALID.error("须且仅须提供公开库标识、分享密钥或阅读凭据之一");
        // 错误口令的计数必须提交后再返回错误，避免异常导致计数回滚。
        var content=transaction.execute(status -> {
            Audience audience;
            if (input.knowledgeBaseId()!=null) {
                audience=db.query("""
                        SELECT knowledge_base_id,name FROM collaboration_catalog
                        WHERE knowledge_base_id=? AND visibility='PUBLIC'
                        """,(rs,n)->new Audience(rs.getObject(1,UUID.class),rs.getString(2),null,null),input.knowledgeBaseId())
                        .stream().findFirst().orElseThrow(()->MISSING.error("该知识库未公开正文"));
            } else if (input.ticket()!=null) {
                audience=db.query("""
                        SELECT l.knowledge_base_id,p.name,t.expires_at
                        FROM collaboration_ticket t JOIN collaboration_link l ON l.id=t.link_id
                        JOIN collaboration_publishable p ON p.knowledge_base_id=l.knowledge_base_id
                        WHERE t.token_hash=? AND t.expires_at>now() AND l.expires_at>now()
                        FOR SHARE OF l
                        """,(rs,n)->new Audience(rs.getObject(1,UUID.class),rs.getString(2),null,
                                rs.getObject(3,OffsetDateTime.class)),digest(input.ticket())).stream().findFirst()
                        .orElseThrow(()->LINK_INVALID.error("阅读凭据已失效，请重新打开分享链接"));
            } else {
                audience=redeem(input.key(),input.password());
                if (audience==null) return null;
            }
            var result=scopes.excerpts(page,audience.library(),null,null,keyword);
            return new ReadPage(audience.name(),audience.ticket(),audience.deadline(),result.records(),
                    page.page(),page.size(),result.total());
        });
        if (content==null) throw LINK_PASSWORD.error("请输入正确的分享口令");
        return content;
    }

    private Audience redeem(String key,String password) {
        record Locked(UUID id,UUID library,String title,String hash,boolean blocked) {}
        var item=db.query("""
                SELECT l.id,l.knowledge_base_id,p.name,l.password_hash,l.blocked_until>clock_timestamp()
                FROM collaboration_link l JOIN collaboration_publishable p ON p.knowledge_base_id=l.knowledge_base_id
                WHERE l.token_hash=? AND l.expires_at>clock_timestamp() AND l.views<l.max_views FOR UPDATE OF l
                """,(rs,n)->new Locked(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                rs.getString(4),rs.getBoolean(5)),digest(key)).stream().findFirst()
                .orElseThrow(()->LINK_INVALID.error("链接已失效或访问次数耗尽"));
        if (item.blocked()) throw THROTTLED.error("口令错误次数过多，请稍后重试");
        if (item.hash()!=null && (!validPassword(password) || !encoder.matches(password,item.hash()))) {
            if (password!=null && !password.isEmpty()) db.update("""
                    UPDATE collaboration_link
                    SET failed_attempts=(failed_attempts+1)%5,
                        blocked_until=CASE WHEN failed_attempts>=4 THEN clock_timestamp()+interval '1 minute' END
                    WHERE id=?
                    """,item.id());
            return null;
        }
        var expiry=db.queryForList("""
                UPDATE collaboration_link SET views=views+1,failed_attempts=0,blocked_until=null
                WHERE id=? AND views<max_views AND expires_at>clock_timestamp()
                RETURNING least(expires_at,clock_timestamp()+interval '10 minutes')
                """,OffsetDateTime.class,item.id()).stream().findFirst()
                .orElseThrow(()->LINK_INVALID.error("链接已失效或访问次数耗尽"));
        var ticket=secret();
        db.update("INSERT INTO collaboration_ticket(token_hash,link_id,expires_at) VALUES (?,?,?)",
                digest(ticket),item.id(),expiry);
        return new Audience(item.library(),item.title(),ticket,expiry);
    }

    private static boolean validPassword(String value) {
        return value!=null && !value.isEmpty() && value.length()<=72
                && StandardCharsets.UTF_8.newEncoder().canEncode(value) && value.getBytes(StandardCharsets.UTF_8).length<=72;
    }

    private static String secret() {
        byte[] bytes=new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String digest(String value) {
        if (value.length()!=43) throw LINK_INVALID.error("分享凭据无效");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    @Scheduled(fixedDelayString="15m")
    void clearExpiredTickets() {
        db.update("DELETE FROM collaboration_ticket WHERE expires_at<=now()");
    }
}
