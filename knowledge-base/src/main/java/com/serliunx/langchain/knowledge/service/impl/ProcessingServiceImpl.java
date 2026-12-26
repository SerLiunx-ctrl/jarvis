package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.*;
import com.serliunx.langchain.knowledge.dto.FileRevision;
import com.serliunx.langchain.knowledge.dto.Processing.*;
import com.serliunx.langchain.knowledge.entity.*;
import com.serliunx.langchain.knowledge.index.*;
import com.serliunx.langchain.knowledge.mapper.*;
import com.serliunx.langchain.knowledge.service.*;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.type.TypeReference;

import java.io.*;
import java.nio.file.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.*;
import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 按账号隔离解析设置、敏感扫描与校正草稿，校正更新只影响单个知识库引用。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class ProcessingServiceImpl implements ProcessingService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final KnowledgeBaseMapper bases;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeFileMapper originals;
    private final KnowledgeDocumentMembershipService membership;
    private final KnowledgeFileService files;
    private final DocumentProcessing processing;
    private final WorkloadService workload;
    private final AccessPolicyService policy;
    private final TransactionTemplate transaction;

    @Value("${spring.servlet.multipart.max-file-size:200MB}")
    private DataSize maxSize;

    private void owned(UUID owner,UUID library,boolean lock) {
        if (library==null) throw INVALID.error("请输入知识库标识");
        var query=Wrappers.<KnowledgeBaseEntity>lambdaQuery().eq(KnowledgeBaseEntity::getId,library)
                .eq(KnowledgeBaseEntity::getOwnerAccountId,owner);
        if (lock) query.last("FOR NO KEY UPDATE");
        if (bases.selectOne(query)==null) throw new KnowledgeApiException(HttpStatus.NOT_FOUND,
                KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,"知识库不存在");
    }

    private KnowledgeDocumentEntity document(UUID library,UUID id,boolean lock) {
        if (id==null) throw INVALID.error("请选择文档");
        var query=Wrappers.<KnowledgeDocumentEntity>lambdaQuery().eq(KnowledgeDocumentEntity::getId,id)
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,library);
        if (lock) query.last("FOR UPDATE");
        var doc=documents.selectOne(query);
        if (doc==null) throw new KnowledgeApiException(HttpStatus.NOT_FOUND,KnowledgeDocumentApiCode.DOCUMENT_NOT_FOUND,"文档不存在");
        return doc;
    }

    /** 查询当前库解析规则，不复制其他知识库设置。 */
    @Override
    public Settings settings(UUID owner,UUID library) {
        owned(owner,library,false);
        return processing.settings(library);
    }

    /** 库设置与提升级别后的旧索引隔离同事务生效，未通过审核的任务不自动外发。 */
    @Override
    @Transactional
    public Settings save(UUID owner,Settings input) {
        var library=input.knowledgeBaseId();
        owned(owner,library,true);
        var rules=processing.checked(input.rules());
        var current=processing.settings(library);
        if (!current.revision().equals(input.revision())) throw CONFLICT.error("解析设置已变化，请刷新后重试");
        boolean review=rules.sensitiveMode().equals("REVIEW");
        if (review || "REVIEW".equals(current.rules().sensitiveMode())) policy.require(owner,"kb:review");
        boolean protect=!"WARN".equals(rules.sensitiveMode()) && !current.rules().equals(rules);
        if (protect) {
            policy.require(owner,"kb:rebuild");
            var docs=db.query("SELECT curated FROM knowledge_document WHERE knowledge_base_id=? ORDER BY id FOR UPDATE",
                    (rs,n)->rs.getBoolean(1),library);
            if (docs.contains(true)) throw CONFLICT.error("库中包含人工切片，请先恢复自动切片再切换敏感处理");
        }
        processing.store(library,rules);
        db.update("""
                UPDATE knowledge_base SET chunk_size_characters=?,chunk_overlap_characters=?,
                search_revision=gen_random_uuid(),updated_at=now() WHERE owner_account_id=? AND id=?
                """,rules.chunkSizeCharacters(),rules.chunkOverlapCharacters(),owner,library);
        if (protect) {
            db.update("""
                    DELETE FROM knowledge_document_chunk c USING knowledge_document d
                    WHERE c.document_id=d.id AND d.knowledge_base_id=?
                    """,library);
            db.update("""
                    UPDATE knowledge_document SET status=CASE WHEN review_state='ARCHIVED' THEN 'FAILED' ELSE 'PENDING' END,
                      chunk_count=null,attempt_count=0,claim_id=null,lease_until=null,
                      paused=false,next_attempt_at=now(),index_stage=null,index_progress_at=now(),index_total_chunks=null,
                      index_processed_chunks=0,last_error=null,search_revision=gen_random_uuid(),indexed_at=null,
                      indexed_version=null,approved_version=null,review_note=null,
                      review_state=CASE WHEN review_state='ARCHIVED' THEN 'ARCHIVED'
                        WHEN kb_review_required(knowledge_base_id) THEN 'DRAFT' ELSE 'APPROVED' END
                    WHERE knowledge_base_id=?
                    """,library);
        }
        policy.audit(owner,"修改解析流水线",library.toString(),"敏感处理 "+rules.sensitiveMode());
        return processing.settings(library);
    }

    /** 根据账号、模板名筛选后分页。 */
    @Override
    public PageResult<Template> templates(UUID owner,String name,PageQuery page) {
        String filter=" FROM kb_processing_template WHERE owner_account_id=? AND strpos(lower(name),lower(?))>0";
        String term=Objects.toString(name,"").strip();
        var total=db.queryForObject("SELECT count(*)"+filter,Long.class,owner,term);
        var rows=db.query("SELECT id,name,rules"+filter+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?",
                (rs,n)->new Template(rs.getObject(1,UUID.class),rs.getString(2),json.readValue(rs.getString(3),Rules.class)),
                owner,term,page.size(),(page.page()-1L)*page.size());
        return new PageResult<>(rows,page.page(),page.size(),total);
    }

    /** 写入规则快照，不向已使用的库反向传播。 */
    @Override
    public Template saveTemplate(UUID owner,Template input) {
        String name=Objects.toString(input.name(),"").strip();
        if (name.isBlank() || name.length()>80 || name.codePoints().anyMatch(Character::isISOControl)) throw INVALID.error("模板名称须为 1 至 80 个有效字符");
        var rules=processing.checked(input.rules());
        var data=json.writeValueAsString(rules);
        UUID id=input.templateId();
        if (id==null) id=db.queryForObject("INSERT INTO kb_processing_template(owner_account_id,name,rules) VALUES(?,?,?::jsonb) RETURNING id",
                UUID.class,owner,name,data);
        else if (db.update("UPDATE kb_processing_template SET name=?,rules=?::jsonb WHERE id=? AND owner_account_id=?",
                name,data,id,owner)!=1) throw MISSING.error("模板不存在");
        return new Template(id,name,rules);
    }

    /** 只允许删除当前账号的模板。 */
    @Override
    public void removeTemplate(UUID owner,UUID templateId) {
        if (db.update("DELETE FROM kb_processing_template WHERE id=? AND owner_account_id=?",templateId,owner)!=1) throw MISSING.error("模板不存在");
    }

    /** 在数据库中限定所属知识库、关键词及检测结果，按添加顺序倒序分页。 */
    @Override
    public PageResult<Report> reports(UUID owner,UUID library,String name,Boolean detected,PageQuery page) {
        owned(owner,library,false);
        String filter="""
                FROM knowledge_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id
                LEFT JOIN kb_processing_result r ON d.id=r.document_id AND d.source_version=r.source_version
                WHERE b.owner_account_id=? AND b.id=? AND strpos(lower(d.file_name),lower(?))>0
                AND (?::boolean IS NULL OR r.scanned_at IS NOT NULL AND (r.findings<>'{}'::jsonb)=?)
                """;
        String term=Objects.toString(name,"").strip();
        var total=db.queryForObject("SELECT count(*) "+filter,Long.class,owner,library,term,detected,detected);
        var rows=db.query("""
                SELECT d.id,d.file_name,d.source_version,d.search_revision,d.status,r.correction IS NOT NULL,
                CASE WHEN r.scanned_at IS NOT NULL THEN r.findings END
                """+filter+" ORDER BY d.created_at DESC,d.id LIMIT ? OFFSET ?",(rs,n)->new Report(
                rs.getObject(1,UUID.class),rs.getString(2),rs.getInt(3),rs.getObject(4,UUID.class),rs.getString(5),
                rs.getBoolean(6),rs.getString(7)==null?null:json.readValue(rs.getString(7),new TypeReference<Map<String,Integer>>(){})),
                owner,library,term,detected,detected,page.size(),(page.page()-1L)*page.size());
        return new PageResult<>(rows,page.page(),page.size(),total);
    }

    /** 获取仅限所有者的校正草稿，读取后复核文件版本。 */
    @Override
    public Draft draft(UUID owner,UUID library,UUID id) {
        owned(owner,library,false);
        var doc=document(library,id,false);
        return workload.manual(owner,()->{
            var source=files.openDownload(owner,doc.getFileId());
            try (var stream=source.content()) {
                var draft=processing.draft(owner,library,id,doc.getSourceVersion(),doc.getSearchRevision(),stream,
                        KnowledgeDocumentInput.limit(maxSize),doc.getFormat());
                verify(document(library,id,false),draft);
                return draft;
            } catch (IOException e) {
                throw UNAVAILABLE.error("读取原件失败");
            } catch (KnowledgeDocumentChunker.InvalidDocumentException e) {
                throw INVALID.error(e.getMessage());
            }
        });
    }

    private void verify(KnowledgeDocumentEntity doc,Draft input) {
        if (input.version()!=doc.getSourceVersion() || !Objects.equals(doc.getSearchRevision(),input.revision())) {
            throw CONFLICT.error("文档已变更，请重新打开校正面板");
        }
    }

    /** 在锁定的文档版本上更新本库正文，保留原件与其他库的索引。 */
    @Override
    @Transactional
    public void correct(UUID owner,Draft input) {
        owned(owner,input.knowledgeBaseId(),true);
        var doc=document(input.knowledgeBaseId(),input.documentId(),true);
        verify(doc,input);
        if (Boolean.TRUE.equals(doc.getCurated()) || "PROCESSING".equals(doc.getStatus())) throw CONFLICT.error("请等待索引完成或先恢复自动切片");
        if ("ARCHIVED".equals(doc.getReviewState())) throw CONFLICT.error("归档文档不可校正");
        String content=input.content();
        if (content!=null && (content.isBlank() || content.length()>1_000_000 || content.indexOf(0)>=0)) throw INVALID.error("校正正文须非空且不超过 100 万字符");
        db.update("""
                INSERT INTO kb_processing_result(document_id,source_version,correction) VALUES(?,?,?)
                ON CONFLICT(document_id) DO UPDATE SET source_version=excluded.source_version,
                correction=excluded.correction,findings='{}',scanned_at=null
                """,doc.getId(),doc.getSourceVersion(),content);
        db.update("""
                UPDATE knowledge_document SET search_revision=gen_random_uuid(),status='PENDING',paused=false,
                next_attempt_at=now(),claim_id=null,lease_until=null,last_error=null,attempt_count=0,index_processed_chunks=0,
                index_total_chunks=null,index_stage=null,index_progress_at=now(),approved_version=null,review_note=null,
                review_state=CASE WHEN kb_review_required(knowledge_base_id) THEN 'DRAFT' ELSE 'PUBLISHED' END
                WHERE id=? AND knowledge_base_id=?
                """,doc.getId(),input.knowledgeBaseId());
        db.update("UPDATE knowledge_base SET search_revision=gen_random_uuid(),updated_at=now() WHERE id=? AND owner_account_id=?",
                input.knowledgeBaseId(),owner);
        policy.audit(owner,"校正解析正文",doc.getId().toString(),content==null?"恢复自动解析":"更新本库正文");
    }

    /** 先校验全部文件的归属，再按读取的原件版本打包，避免打包时切换到另一版内容。 */
    @Override
    public Path download(UUID owner,Download input) throws IOException {
        if (input.fileIds()==null || input.fileIds().isEmpty() || input.fileIds().size()>100
                || input.fileIds().stream().anyMatch(Objects::isNull)) throw INVALID.error("请选择 1 至 100 份原件");
        var ids=new LinkedHashSet<>(input.fileIds());
        var rows=originals.selectList(Wrappers.<KnowledgeFileEntity>lambdaQuery()
                .eq(KnowledgeFileEntity::getOwnerAccountId,owner).in(KnowledgeFileEntity::getId,ids)
                .orderByAsc(KnowledgeFileEntity::getId));
        if (rows.size()!=ids.size()) throw new KnowledgeApiException(HttpStatus.NOT_FOUND,KnowledgeFileApiCode.FILE_NOT_FOUND,"文件不存在");
        if (rows.stream().mapToLong(KnowledgeFileEntity::getSizeBytes).sum()>100*1024*1024L) throw INVALID.error("批量下载最多 100 MiB，请分批选择");
        var names=new HashSet<String>();
        var result=Files.createTempFile("jarvis-files-",".zip");
        try {
            try (var archive=new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(result)))) {
                byte[] buffer=new byte[16*1024];
                for (var file:rows) {
                    var folder=Objects.toString(file.getFolder(),"");
                    String prefix=folder.isEmpty()?"":folder+"/";
                    String name=prefix+file.getFileName();
                    if (name.contains("\\") || name.contains(":") || Arrays.stream(name.split("/",-1))
                            .anyMatch(s->s.isBlank()||s.equals(".")||s.equals(".."))) throw INVALID.error("目录或文件名不适合打包，请先调整");
                    for (int i=2;!names.add(name.toLowerCase(Locale.ROOT));i++) name=prefix+i+"-"+file.getFileName();
                    long remaining=file.getSizeBytes();
                    try (var content=files.openDownload(owner,file.getId(),file.getCurrentVersion()).content()) {
                        archive.putNextEntry(new ZipEntry(name));
                        for (int n;(n=content.read(buffer))!=-1;) {
                            if ((remaining-=n)<0) throw CONFLICT.error("原件大小不符，已停止打包");
                            archive.write(buffer,0,n);
                        }
                        if (remaining!=0) throw CONFLICT.error("未能完整读取文件，已停止打包");
                        archive.closeEntry();
                    }
                }
            }
            policy.require(owner,"document:download");
            policy.require(owner,"document:read");
            policy.require(owner,"kb:tasks");
            return result;
        } catch (IOException | RuntimeException failure) {
            Files.deleteIfExists(result);
            throw failure;
        }
    }

    /** 先校验整个包，再以独立的文件事务调用既有预占、存储与引用流程。 */
    @Override
    public List<Imported> importZip(UUID owner,UUID library,InputStream zip) {
        owned(owner,library,false);
        int max=Math.min(ArchiveImport.MAX_BYTES,KnowledgeDocumentInput.limit(maxSize));
        try {
            return KnowledgeDocumentInput.withFile(zip,max,path->ArchiveImport.read(path,max,(name,folder,length,stream)->
                transaction.execute(tx->{
                    policy.require(owner,"document:upload");
                    policy.require(owner,"document:archive-upload");
                    var doc=membership.upload(owner,library,name,length,stream,null,null);
                    if (!folder.isEmpty()) {
                        policy.require(owner,"document:update");
                        files.organize(owner,new FileRevision.Organize(doc.fileId(),folder,List.of()));
                    }
                    return doc.id();
                })));
        } catch (IOException | KnowledgeDocumentChunker.InvalidDocumentException e) {
            throw INVALID.error("ZIP 压缩包超过限制或读取失败");
        }
    }
}
