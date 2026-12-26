package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.CollaborationService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.serliunx.langchain.knowledge.service.CollaborationCode.*;
import static com.serliunx.langchain.knowledge.service.impl.CollaborationQueries.*;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;

/**
 * 管理协作角色及文档白名单，在双重鉴权的范围内处理文档和检索。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
class CollaborationServiceImpl implements CollaborationService {
    private final JdbcTemplate db;
    private final CollaborationQueries scopes;
    private final KnowledgeSearchService retrieval;
    private final KnowledgeDocumentService documents;
    private final AccessPolicyService policy;

    /** 查询本人拥有和获准协作的知识库。 */
    @Override
    public PageResult<Library> libraries(UUID actor, UUID knowledgeBaseId, String name, PageQuery query) {
        return scopes.page(Library.class,query,"""
                b.id AS knowledge_base_id,b.name,a.access_level,b.updated_at,
                coalesce(p.visibility,'PRIVATE') AS visibility,coalesce(p.description,'') AS description
                ""","""
                FROM collaboration_access a JOIN knowledge_base b ON a.knowledge_base_id=b.id
                LEFT JOIN collaboration_publication p ON p.knowledge_base_id=b.id
                WHERE a.account_id=? AND (?::uuid IS NULL OR b.id=?) AND strpos(lower(b.name),lower(?))>0
                ""","b.updated_at DESC,b.id",actor,knowledgeBaseId,knowledgeBaseId,term(name));
    }

    /** 按协作权限查询有效文档。 */
    @Override
    public PageResult<Doc> documents(UUID actor, UUID knowledgeBaseId, String name, PageQuery query) {
        scopes.access(actor,knowledgeBaseId,READER);
        return scopes.page(Doc.class,query,
                "document_id,file_name,format,status,access_level,restricted", """
                FROM collaboration_document WHERE account_id=? AND knowledge_base_id=? AND strpos(lower(file_name),lower(?))>0
                ""","created_at DESC,document_id",actor,knowledgeBaseId,term(name));
    }

    /** 查询可读文档中的已发布正文。 */
    @Override
    public PageResult<Excerpt> chapters(UUID actor, UUID knowledgeBaseId, UUID documentId, PageQuery query) {
        scopes.visible(actor,knowledgeBaseId,documentId,READER);
        return scopes.excerpts(query,knowledgeBaseId,actor,documentId,null);
    }

    private List<UUID> readable(UUID actor, UUID library) {
        return db.queryForList("""
                SELECT document_id FROM collaboration_document WHERE account_id=? AND knowledge_base_id=?
                ORDER BY document_id
                """,UUID.class,actor,library);
    }

    /** 在获准的文档范围执行混合检索。 */
    @Override
    public List<KnowledgeSearchMatch> search(UUID actor, Question input) {
        UUID library = input.knowledgeBaseId();
        var owner = scopes.access(actor,library,READER).owner();
        int limit = input.topK()==null ? KnowledgeSearchService.DEFAULT_TOP_K : input.topK();
        if (limit<1 || limit>KnowledgeSearchService.MAX_TOP_K || input.question()==null || input.question().isBlank()
                || input.question().codePointCount(0,input.question().length())>KnowledgeSearchService.MAX_QUESTION_LENGTH) {
            throw INVALID.error("请输入有效问题和1至20之间的返回数量");
        }
        policy.require(owner,"kb:search");
        var candidates = retrieval.searchAccessible(owner, actor, library, readable(actor,library), input.question(), limit);
        // 模型推理期间权限或有效期可能改变，返回前应按当前可见范围再次过滤。
        scopes.access(actor,library,READER);
        var current = new HashSet<>(readable(actor,library));
        return candidates.stream().filter(m -> m.knowledgeBaseId().equals(library) && current.contains(m.documentId()))
                .limit(limit).toList();
    }

    /** 上传文档到协作库并计入所有者额度。 */
    @Override
    public UUID upload(UUID actor, UUID knowledgeBaseId, MultipartFile file) {
        var owner = scopes.access(actor,knowledgeBaseId,EDITOR).owner();
        policy.require(owner,"document:upload");
        long cap = policy.limit(actor,"fileBytes");
        if (cap>=0 && file.getSize()>cap) throw com.serliunx.langchain.knowledge.service.ResourceQuotaCode.FILE_BYTES.failure();
        try (var content=file.getInputStream()) {
            var result=documents.upload(owner,knowledgeBaseId,file.getOriginalFilename(),file.getSize(),content);
            policy.audit(actor,"协作上传",knowledgeBaseId.toString(),result.id().toString());
            return result.id();
        } catch (IOException exception) {
            throw INVALID.error("读取上传内容失败");
        }
    }

    /** 重建可编辑文档的索引。 */
    @Override
    @Transactional
    public void reindex(UUID actor, DocumentInput input) {
        var owner = scopes.access(actor,input.knowledgeBaseId(),EDITOR).owner();
        scopes.visible(actor,input.knowledgeBaseId(),input.documentId(),EDITOR);
        policy.require(owner,"kb:rebuild");
        documents.reindex(owner,input.knowledgeBaseId(),input.documentId());
        policy.audit(actor,"协作重建",input.knowledgeBaseId().toString(),input.documentId().toString());
    }

    /** 移除文档引用并保留原件。 */
    @Override
    @Transactional
    public void unlink(UUID actor, UUID knowledgeBaseId, UUID documentId) {
        var owner = scopes.access(actor,knowledgeBaseId,EDITOR).owner();
        scopes.visible(actor,knowledgeBaseId,documentId,EDITOR);
        policy.require(owner,"document:delete");
        documents.delete(owner,knowledgeBaseId,documentId);
        policy.audit(actor,"协作移除文档",knowledgeBaseId.toString(),documentId.toString());
    }

    /** 查询库级协作者或文档白名单。 */
    @Override
    public PageResult<Grant> grants(UUID actor, UUID knowledgeBaseId, UUID documentId, PageQuery query) {
        scopes.access(actor,knowledgeBaseId,documentId==null ? MANAGER : OWNER);
        return scopes.page(Grant.class,query,"""
                g.id,g.access_level,CASE WHEN g.account_id IS NOT NULL THEN 'ACCOUNT'
                  WHEN g.team_id IS NOT NULL THEN 'TEAM' ELSE u.kind END AS kind,
                coalesce(a.username,t.name || coalesce(' / ' || u.name,'')) AS label
                ""","""
                FROM collaboration_grant g LEFT JOIN account a ON a.id=g.account_id
                LEFT JOIN collaboration_unit u ON u.id=g.unit_id
                LEFT JOIN collaboration_team t ON t.id=coalesce(g.team_id,u.team_id)
                WHERE g.knowledge_base_id=? AND g.document_id IS NOT DISTINCT FROM ?::uuid
                ""","g.created_at DESC,g.id",knowledgeBaseId,documentId);
    }

    /** 添加协作者或调整角色。 */
    @Override
    @Transactional
    public void grant(UUID actor, GrantInput input) {
        var library=input.knowledgeBaseId();
        var access=scopes.access(actor,library,input.documentId()==null ? MANAGER : OWNER);
        UUID account=term(input.username()).isEmpty() ? null : scopes.user(input.username());
        if ((account==null ? 0:1)+(input.teamId()==null ? 0:1)+(input.unitId()==null ? 0:1)!=1) {
            throw INVALID.error("请指定一个账号、组织、部门或用户组");
        }
        if (access.owner().equals(account)) throw INVALID.error("所有者始终拥有完整权限");
        if (input.accessLevel()==null || input.accessLevel()<READER || input.accessLevel()>=access.level()
                || (input.documentId()!=null && input.accessLevel()>EDITOR)) throw DENIED.error("无法授予该级别");
        if (input.documentId()!=null && !Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM collaboration_restriction r JOIN knowledge_document d ON r.document_id=d.id
                              WHERE d.knowledge_base_id=? AND d.id=?)
                """,Boolean.class,library,input.documentId()))) throw INVALID.error("请先启用该文档的访问限制");
        if (account==null && !Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM collaboration_team t LEFT JOIN collaboration_unit u ON u.team_id=t.id
                    WHERE t.owner_account_id=? AND (t.id=? OR u.id=?))
                """,Boolean.class,access.owner(),input.teamId(),input.unitId()))) {
            throw DENIED.error("只能关联库所有者管理的组织或分组");
        }
        saveGrant(library,input.documentId(),account,input.teamId(),input.unitId(),input.accessLevel(),access.level(),false);
        policy.audit(actor,"保存协作授权",library.toString(),"目标 " + (account!=null ? account :
                input.teamId()!=null ? input.teamId() : input.unitId()) + "，级别 " + input.accessLevel()
                + (input.documentId()==null ? "" : "，文档 " + input.documentId()));
    }

    private void saveGrant(UUID library, UUID doc, UUID account, UUID team, UUID unit, int level, int maximum, boolean raiseOnly) {
        int rows=db.update("""
                INSERT INTO collaboration_grant AS g (knowledge_base_id,document_id,account_id,team_id,unit_id,access_level)
                VALUES (?,?,?,?,?,?)
                ON CONFLICT (knowledge_base_id,(coalesce(document_id,knowledge_base_id)),(coalesce(account_id,team_id,unit_id)))
                DO UPDATE SET access_level=CASE WHEN ? THEN greatest(g.access_level,excluded.access_level) ELSE excluded.access_level END
                WHERE g.access_level<?
                """,library,doc,account,team,unit,level,raiseOnly,maximum);
        if (rows!=1) throw DENIED.error("管理员无法调整同级授权");
    }

    /** 收回指定协作授权。 */
    @Override
    @Transactional
    public void revoke(UUID actor, UUID grantId) {
        var grant=db.query("""
                SELECT knowledge_base_id,document_id,access_level FROM collaboration_grant WHERE id=? FOR UPDATE
                """,(rs,n)->new RecordGrant(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getInt(3)),grantId)
                .stream().findFirst().orElseThrow(()->MISSING.error("未找到授权"));
        var scope=scopes.access(actor,grant.library(),grant.doc()==null ? MANAGER : OWNER);
        if (grant.level()>=scope.level()) throw DENIED.error("管理员无法移除同级授权");
        changed(db.update("DELETE FROM collaboration_grant WHERE id=? AND knowledge_base_id=?",grantId,grant.library()));
        policy.audit(actor,"收回协作授权",grant.library().toString(),grantId.toString());
    }

    private record RecordGrant(UUID library,UUID doc,int level) {}

    /** 切换文档可见性。 */
    @Override
    @Transactional
    public void restrict(UUID actor, Restriction input) {
        var library=input.knowledgeBaseId();
        scopes.access(actor,library,OWNER);
        if (input.restricted()==null) throw INVALID.error("请指定是否限制文档");
        var id=input.documentId();
        if (db.queryForList("SELECT id FROM knowledge_document WHERE knowledge_base_id=? AND id=? FOR UPDATE",
                UUID.class,library,id).isEmpty()) throw MISSING.error("找不到文档");
        if (input.restricted()) {
            db.update("INSERT INTO collaboration_restriction(document_id) VALUES (?) ON CONFLICT DO NOTHING",id);
        } else {
            db.update("DELETE FROM collaboration_restriction WHERE document_id=?",id);
        }
        policy.audit(actor,input.restricted()?"限制协作文档":"恢复文档继承",library.toString(),id.toString());
    }

    /** 提交访问申请。 */
    @Override
    @Transactional
    public void apply(UUID actor, Apply input) {
        if (input.requestedLevel()==null || input.requestedLevel()<READER || input.requestedLevel()>EDITOR
                || term(input.note()).length()>300) throw INVALID.error("申请角色或申请理由无效");
        int count=db.update("""
                INSERT INTO collaboration_request(knowledge_base_id,account_id,requested_level,note)
                SELECT p.knowledge_base_id,?,?,? FROM collaboration_catalog p
                LEFT JOIN collaboration_access a ON a.knowledge_base_id=p.knowledge_base_id AND a.account_id=?
                WHERE p.knowledge_base_id=? AND coalesce(a.access_level,0)<? ON CONFLICT DO NOTHING
                """,actor,input.requestedLevel(),term(input.note()),actor,input.knowledgeBaseId(),input.requestedLevel());
        if (count!=1) throw CONFLICT.error("知识库已下架、权限已满足或已有待审批申请");
        policy.audit(actor,"申请知识库协作",input.knowledgeBaseId().toString(),"级别 " + input.requestedLevel());
    }

    /** 查询本人提交或待审批的申请。 */
    @Override
    public PageResult<AccessRequest> requests(UUID actor, UUID knowledgeBaseId, PageQuery query) {
        if (knowledgeBaseId!=null) scopes.access(actor,knowledgeBaseId,MANAGER);
        String where=knowledgeBaseId==null ? "r.account_id=?" : "r.knowledge_base_id=?";
        return scopes.page(AccessRequest.class,query,"""
                r.id,a.username,b.name,r.requested_level,r.note,r.status,r.created_at,r.reviewed_at
                ""","""
                FROM collaboration_request r JOIN knowledge_base b ON b.id=r.knowledge_base_id
                JOIN account a ON a.id=r.account_id WHERE
                """+where,"(r.status='PENDING') DESC,r.created_at DESC,r.id",knowledgeBaseId==null?actor:knowledgeBaseId);
    }

    /** 审批协作申请。 */
    @Override
    @Transactional
    public void review(UUID actor, Review input) {
        if (input.approve()==null) throw INVALID.error("请指定审批结果");
        record Pending(UUID library, UUID account, int level) {}
        var row=db.query("""
                SELECT knowledge_base_id,account_id,requested_level FROM collaboration_request
                WHERE id=? AND status='PENDING' FOR UPDATE
                """,(rs,n)->new Pending(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getInt(3)),
                input.requestId()).stream().findFirst().orElseThrow(()->CONFLICT.error("申请不存在或已审批"));
        var access=scopes.access(actor,row.library(),MANAGER);
        if (input.approve()) saveGrant(row.library(),null,row.account(),null,null,row.level(),access.level(),true);
        changed(db.update("""
                UPDATE collaboration_request SET status=?,reviewed_at=now(),reviewed_by=? WHERE id=?
                """,input.approve()?"APPROVED":"REJECTED",actor,input.requestId()));
        policy.audit(actor,input.approve()?"同意协作申请":"拒绝协作申请",row.library().toString(),row.account().toString());
    }
}
