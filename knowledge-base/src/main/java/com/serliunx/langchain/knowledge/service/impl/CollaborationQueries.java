package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.Collaboration.Excerpt;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.UUID;
import static com.serliunx.langchain.knowledge.service.CollaborationCode.*;

/**
 * 对协作关系、组织成员与分享内容作服务端分页，统一执行资源归属检查。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@RequiredArgsConstructor
class CollaborationQueries {
    private final JdbcTemplate db;

    static final int READER = 1;
    static final int EDITOR = 2;
    static final int MANAGER = 3;
    static final int OWNER = 4;

    record Access(UUID owner, int level) {}

    Access access(UUID actor, UUID library, int minimum) {
        var value = db.query("""
                SELECT b.owner_account_id, a.access_level
                FROM collaboration_access a JOIN knowledge_base b ON b.id=a.knowledge_base_id
                WHERE a.account_id=? AND b.id=?
                """, (rs,n) -> new Access(rs.getObject(1,UUID.class),rs.getInt(2)), actor,library)
                .stream().findFirst().orElseThrow(() -> MISSING.error("找不到可访问的知识库"));
        if (value.level < minimum) throw DENIED.error("协作角色无权执行此操作");
        return value;
    }

    void visible(UUID actor, UUID library, UUID document, int minimum) {
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM collaboration_document
                WHERE account_id=? AND knowledge_base_id=? AND document_id=? AND access_level>=?)
                """,Boolean.class,actor,library,document,minimum))) throw MISSING.error("找不到可操作的文档");
    }

    UUID user(String username) {
        return db.queryForList("SELECT id FROM account WHERE enabled AND username=?",UUID.class,term(username))
                .stream().findFirst().orElseThrow(() -> MISSING.error("未找到可用账号，请核对用户名"));
    }

    static String term(String value) {
        String text = value == null ? "" : value.strip();
        if (text.length() > 500 || text.indexOf(0)>=0) throw INVALID.error("输入内容过长或包含无效字符");
        return text;
    }

    static String title(String value) {
        String text = term(value);
        if (text.isEmpty() || text.length()>80) throw INVALID.error("名称须为1至80个字符");
        return text;
    }

    static void changed(int count) {
        if (count != 1) throw MISSING.error("资源不存在或已被移除");
    }

    // select、from、order 均为服务内的固定 SQL 片段，所有请求参数只通过 JDBC 绑定。
    <T> PageResult<T> page(Class<T> type, PageQuery q, String select, String from, String order, Object... params) {
        long total = db.queryForObject("SELECT count(*) " + from,Long.class,params);
        var bound = Arrays.copyOf(params,params.length+2);
        bound[params.length] = q.size();
        bound[params.length+1] = (long)(q.page()-1)*q.size();
        var rows = db.query("SELECT " + select + " " + from + " ORDER BY " + order + " LIMIT ? OFFSET ?",
                DataClassRowMapper.newInstance(type),bound);
        return new PageResult<>(rows,q.page(),q.size(),total);
    }

    PageResult<Excerpt> excerpts(PageQuery page, UUID library, UUID actor, UUID document, String search) {
        String condition = actor == null ? """
                AND NOT EXISTS(SELECT FROM collaboration_restriction r WHERE r.document_id=d.id)
                AND (strpos(lower(f.file_name),lower(?))>0 OR strpos(lower(c.content),lower(?))>0)
                """ : """
                AND EXISTS(SELECT FROM collaboration_document v WHERE v.account_id=? AND v.document_id=d.id)
                AND d.id=?
                """;
        return page(Excerpt.class,page,
                "f.file_name,c.chunk_index,c.heading_path,c.content,c.page_number,c.sheet_name,c.cell_range", """
                FROM knowledge_effective_document d
                JOIN knowledge_base b ON b.id=d.knowledge_base_id
                JOIN knowledge_file f ON f.id=d.file_id AND f.owner_account_id=b.owner_account_id
                JOIN knowledge_document_chunk c ON c.document_id=d.id AND NOT c.disabled
                WHERE d.knowledge_base_id=? AND d.indexed_at IS NOT NULL
                AND d.embedding_provider=b.embedding_provider AND d.embedding_model=b.embedding_model
                AND d.embedding_dimensions=b.embedding_dimensions
                """ + condition,"f.file_name,d.id,c.chunk_index,c.id", library,
                actor == null ? search : actor, actor == null ? search : document);
    }
}
