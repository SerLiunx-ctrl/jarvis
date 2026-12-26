package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.Processing.*;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 读取每个库独立的解析规则与校正快照，统一校验人工维护、预览和自动索引路径。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@RequiredArgsConstructor
public class DocumentProcessing {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final KnowledgeDocumentChunker chunker;
    private final KnowledgeDocumentIndexProperties props;

    /** 检查规则，提前拒绝无效或超出限制的表达式。 */
    public Rules checked(Rules rules) {
        try {
            return ProcessingSession.validate(rules);
        } catch (InvalidDocumentException e) {
            throw INVALID.error(e.getMessage());
        }
    }

    /** 读取策略，切片长度始终以知识库当前生效值为准。 */
    public Settings settings(UUID library) {
        return db.queryForObject("""
                SELECT coalesce(p.revision,b.search_revision), p.rules,
                       coalesce(b.chunk_size_characters,?),coalesce(b.chunk_overlap_characters,?)
                FROM knowledge_base b LEFT JOIN kb_processing p ON p.knowledge_base_id=b.id WHERE b.id=?
                """,(rs,n)-> {
            int size=rs.getInt(3), overlap=rs.getInt(4);
            String data=rs.getString(2);
            var r=data==null?Rules.defaults(size,overlap):json.readValue(data,Rules.class);
            return new Settings(library,rs.getObject(1,UUID.class),new Rules(r.sensitiveMode(),r.normalizeSpace(),
                    r.removePatterns(),r.fields(),r.removeMargins(),r.pdfColumns(),r.headerRows(),r.joinColumn(),
                    r.slideNotes(),size,overlap));
        },props.chunkSizeCharacters(),props.chunkOverlapCharacters(),library);
    }

    /** 在持有知识库锁的事务内写入策略，同时刷新规则版本。 */
    public void store(UUID library, Rules rules) {
        db.update("""
                INSERT INTO kb_processing(knowledge_base_id,sensitive_mode,rules) VALUES(?,?,?::jsonb)
                ON CONFLICT(knowledge_base_id) DO UPDATE SET sensitive_mode=excluded.sensitive_mode,
                rules=excluded.rules,revision=gen_random_uuid()
                """,library,rules.sensitiveMode(),json.writeValueAsString(checked(rules)));
    }

    String correction(UUID document,boolean ownerPreview) {
        if (document==null) return null;
        return db.query("""
                SELECT r.correction FROM kb_processing_result r JOIN knowledge_document d ON d.id=r.document_id
                AND d.source_version=r.source_version WHERE d.id=? AND r.correction IS NOT NULL
                AND (? OR d.review_state IN ('PUBLISHED','APPROVED'))
                """,(rs,n)->rs.getString(1),document,ownerPreview).stream().findFirst().orElse(null);
    }

    // 统计结果受原件版本及任务领取标识约束，终止的任务不能覆盖替换后的文件。
    void report(UUID document, UUID claimId, ProcessingSession session) {
        if (document==null || claimId==null) return;
        db.update("""
                INSERT INTO kb_processing_result(document_id,source_version,findings,scanned_at)
                SELECT id,source_version,?::jsonb,now() FROM knowledge_document
                WHERE id=? AND claim_id=? AND lease_until>now() FOR UPDATE
                ON CONFLICT(document_id) DO UPDATE SET findings=excluded.findings,scanned_at=now()
                """,json.writeValueAsString(session.findings()),document,claimId);
    }

    /** 原文校正仅允许文件所有者读取，保留切分前正文供确认，绝不复用线上结果缓存。 */
    public Draft draft(UUID owner,UUID library,UUID document,int version,UUID revision,
                       InputStream source, int maxBytes, String format) throws IOException {
        var rules=settings(library).rules();
        var session=new ProcessingSession(rules,true);
        String correction=correction(document,true);
        if (correction!=null) session.text(correction);
        else {
            try {
                chunker.split(owner,source,format,maxBytes,4096,0,props.maxChunksPerDocument(),null,null,session);
            } catch (InvalidDocumentException failure) {
                if (!"文档没有可索引的文本".equals(failure.getMessage()) || session.extracted().isBlank()) throw failure;
            }
        }
        return new Draft(library,document,version,revision,session.extracted(),session.findings());
    }

    /** 仅按本库规则切分，不调用语义模型，不保存结果。 */
    public List<KnowledgeDocumentChunker.TextChunk> preview(UUID owner,UUID library,InputStream stream,
                String format,int maxBytes,KnowledgeIndexSettings config) throws IOException {
        return chunker.split(owner,stream,format,maxBytes,config.chunkSizeCharacters(),config.chunkOverlapCharacters(),
                props.maxChunksPerDocument(),null,null,new ProcessingSession(settings(library).rules(),false));
    }

    /** 拦截可能把未审核内容发送给外部模型或直接公开的操作，写入前须在库锁内再次校验。 */
    public void requireApprovedInput(UUID library,String action) {
        if (Set.of("ADD","EDIT","MERGE","ENABLE","PREVIEW").contains(action)
                && Boolean.TRUE.equals(db.queryForObject("SELECT kb_review_required(?)",Boolean.class,library))) {
            if ("PREVIEW".equals(action)) throw CONFLICT.error("本库需要审核，预览时请关闭模型增强");
            throw CONFLICT.error("本库需要审核，请通过解析校正提交新正文");
        }
    }

    /** 人工新增、编辑及合并先校验提交文本。需要审核的库仅允许通过校正草稿更新正文。 */
    public void validateEdit(UUID library,KnowledgeDocumentChunkEntity piece,String action) {
        var rules=settings(library).rules();
        requireApprovedInput(library,action);
        if (!Set.of("ADD","EDIT","MERGE","EMBED","ENABLE").contains(action)) return;
        try {
            var scan=new ProcessingSession(rules,false);
            var body=scan.text(piece.getContent());
            var title=scan.field(piece.getHeadingPath());
            if (body.isBlank() || body.length()>32_000 || title!=null && title.length()>1024) throw INVALID.error("处理后切片内容无效或过长");
            if (Set.of("ENABLE","EMBED").contains(action) && (!Objects.equals(body,piece.getContent())
                    || !Objects.equals(title,piece.getHeadingPath()))) throw CONFLICT.error("请先按当前策略修改切片");
            piece.setContent(body);
            piece.setHeadingPath(title);
        } catch (InvalidDocumentException e) {
            throw INVALID.error(e.getMessage());
        }
    }
}
