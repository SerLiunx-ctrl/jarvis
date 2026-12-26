package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.*;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentApiCode;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.DENIED;

/**
 * 在应用入口与检索交付时复核来源网段、密钥和文档范围。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@RequiredArgsConstructor
class ApplicationGuard {
    private final JdbcTemplate db;
    private final KnowledgeDocumentMapper documents;
    private final ObjectMapper json;

    record Rules(KnowledgeSearchStrategy strategy, Map<UUID,List<UUID>> scopes) {}

    UUID check(UUID appId, boolean primary, byte[] digest, String remoteAddress) {
        var keys = db.query("""
                SELECT k.id FROM knowledge_application a
                LEFT JOIN kb_app_key k ON k.app_id=a.id AND k.digest=? AND (k.expires_at IS NULL OR k.expires_at>now())
                WHERE a.id=? AND a.enabled AND (a.key_expires_at IS NULL OR a.key_expires_at>now())
                  AND (cardinality(a.allowed_networks)=0 OR ?::inet <<= ANY(a.allowed_networks))
                  AND ((? AND a.app_key_digest=?) OR k.id IS NOT NULL)
                """,(rs,n)->rs.getObject(1,UUID.class),digest,appId,remoteAddress,primary,digest);
        if (keys.isEmpty()) throw ApplicationServiceImpl.invalidCredentials();
        return keys.getFirst();
    }

    Rules rules(UUID app, List<UUID> libraries) {
        var rows = db.query("""
                SELECT a.app_strategy::text, s.library_id,s.document_ids FROM knowledge_application a
                  LEFT JOIN kb_app_scope s ON s.app_id=a.id AND s.library_id=ANY(?::uuid[])
                 WHERE a.id=?
                """,rs->{
            Map<UUID,List<UUID>> scopes=new HashMap<>();
            KnowledgeSearchStrategy strategy=null;
            if (!rs.next()) throw ApplicationServiceImpl.invalidCredentials();
            if (rs.getString(1)!=null) strategy=json.readValue(rs.getString(1),KnowledgeSearchStrategy.class);
            do {
                if (rs.getObject(2)!=null) scopes.put(rs.getObject(2,UUID.class), List.of((UUID[]) rs.getArray(3).getArray()));
            } while(rs.next());
            return new Rules(strategy,Map.copyOf(scopes));
        },libraries.toArray(UUID[]::new),app);
        return Objects.requireNonNull(rows);
    }

    void require(ApplicationPrincipal app, UUID library, UUID document) {
        if (document==null || !Boolean.TRUE.equals(db.queryForObject("SELECT kb_app_visible(?,?,?)",
                Boolean.class,app.appId(),library,document))) throw hidden();
    }

    void requirePublished(ApplicationPrincipal app, UUID library, UUID document) {
        require(app,library,document);
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM knowledge_effective_document WHERE knowledge_base_id=? AND id=?)
                """, Boolean.class,library,document))) throw hidden();
    }

    void requireUnrestricted(UUID app, UUID library) {
        if (Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM kb_app_scope WHERE app_id=? AND library_id=?)",Boolean.class,app,library)))
            throw DENIED.error("文档受限应用不能整体修改或删除知识库");
    }

    void removeOrphans(UUID app) {
        db.update("""
                DELETE FROM kb_app_scope s WHERE app_id=? AND NOT EXISTS(
                  SELECT 1 FROM knowledge_application_grant g WHERE g.application_id=s.app_id AND g.knowledge_base_id=s.library_id)
                """,app);
    }

    void includeUpload(UUID app, UUID library, UUID document) {
        db.update("UPDATE kb_app_scope SET document_ids=array_append(document_ids,?) WHERE app_id=? AND library_id=?",
                document,app,library);
    }

    PageResult<KnowledgeDocumentResponse> list(UUID app, UUID library, PageQuery pagination) {
        var page=documents.selectPage(new Page<>(pagination.page(),pagination.size()),
                Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                    .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,library)
                    .apply("kb_app_visible({0},knowledge_base_id,id)",app)
                    .orderByDesc(KnowledgeDocumentEntity::getCreatedAt,KnowledgeDocumentEntity::getId));
        return new PageResult<>(page.getRecords().stream().map(KnowledgeDocumentServiceImpl::toResponse).toList(),
                page.getCurrent(),page.getSize(),page.getTotal());
    }

    private static KnowledgeApiException hidden() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND,KnowledgeDocumentApiCode.DOCUMENT_NOT_FOUND,"文档不存在");
    }
}
