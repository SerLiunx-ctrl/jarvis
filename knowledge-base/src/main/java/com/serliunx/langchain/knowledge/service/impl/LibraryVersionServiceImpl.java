package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.*;
import com.serliunx.langchain.knowledge.dto.LibraryVersions.*;
import com.serliunx.langchain.knowledge.dto.ModelDirectory.Intelligence;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentChunkMapper;
import com.serliunx.langchain.knowledge.service.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import tools.jackson.databind.ObjectMapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 跨版本迁移原件、独立切片、向量和库设置，事务回滚时由文件服务清理写入。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class LibraryVersionServiceImpl implements LibraryVersionService {
    private static final String SNAPSHOTS="""
            SELECT id,label,published,size_bytes,jsonb_array_length(manifest->'documents'),created_at
            FROM kb_snapshot WHERE owner_account_id=? AND knowledge_base_id=?
            """;
    private static final int UNIT=1024*1024;
    private static final long MAX_EXPANDED=1024L*UNIT;
    private final KnowledgeFileService files;
    private final KnowledgeBaseService libraries;
    private final KnowledgeDocumentMembershipService membership;
    private final KnowledgeDocumentChunkMapper chunks;
    private final KnowledgeSearchService search;
    private final KnowledgeModelService models;
    private final AccessPolicyService policy;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    private record Document(UUID id,UUID fileId,String name,String format,long size,String hash,int version,
                            UUID revision,boolean curated,int length,int overlap,int inputVersion,int chunks,
                            String provider,String model,int dimensions,OffsetDateTime start,OffsetDateTime end,
                            Map<String,String> metadata, boolean restricted,String folder,List<String> tags,
                            Integer indexedVersion) {
        private boolean sameFile(Document other) {
            return fileId.equals(other.fileId) && version==other.version && name.equals(other.name)
                    && (folder==null || folder.equals(other.folder)) && (tags==null || tags.equals(other.tags));
        }
    }
    private record Manifest(String format,KnowledgeBaseRequest config,KnowledgeSearchSettings search,
                            Intelligence intelligence,List<Document> documents) {}
    private record Piece(String content,String heading,Integer page,String sheet,String range,boolean disabled,String vector) {}

    private Snapshot snapshot(java.sql.ResultSet row, int n) throws java.sql.SQLException {
        return new Snapshot(row.getObject(1,UUID.class),row.getString(2),row.getBoolean(3),row.getLong(4),
                row.getInt(5),row.getObject(6,OffsetDateTime.class));
    }

    /** 分页查看快照。 */
    @Override
    public PageResult<Snapshot> list(UUID owner, PageQuery page, UUID knowledgeBaseId) {
        libraries.find(owner,knowledgeBaseId);
        long total=db.queryForObject("SELECT count(*) FROM kb_snapshot WHERE owner_account_id=? AND knowledge_base_id=?",
                Long.class,owner,knowledgeBaseId);
        return new PageResult<>(db.query(SNAPSHOTS+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?",this::snapshot,
                owner,knowledgeBaseId,page.size(),(long)(page.page()-1)*page.size()),page.page(),page.size(),total);
    }

    private Manifest capture(UUID owner, UUID id) {
        var b=libraries.find(owner,id);
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (
                    SELECT FROM knowledge_document d JOIN knowledge_file f ON f.id=d.file_id
                    WHERE d.knowledge_base_id=? AND (
                        d.review_state<>'PUBLISHED' OR d.source_version IS DISTINCT FROM f.current_version
                        OR ((d.indexed_at IS NOT NULL OR d.chunk_count>0)
                           AND d.indexed_version IS DISTINCT FROM d.source_version)))
                """,Boolean.class,id))) {
            throw CONFLICT.error("库中有未发布、归档或索引与原件版本不一致的文档，请先完成审核和索引");
        }
        var settings=new KnowledgeBaseRequest(b.name(),b.embeddingProvider(),b.embeddingModel(),b.embeddingDimensions(),
                b.chunkSizeCharacters(),b.chunkOverlapCharacters());
        var docs=db.query("""
                SELECT d.*,f.folder,f.tag_list,f.sha256,f.current_version,f.file_name AS original,f.size_bytes AS bytes,
                    EXISTS(SELECT FROM collaboration_restriction WHERE document_id=d.id) AS restricted
                FROM knowledge_document d JOIN knowledge_file f ON d.file_id=f.id
                JOIN knowledge_base b ON d.knowledge_base_id=b.id
                WHERE b.id=? AND b.owner_account_id=? AND f.owner_account_id=? ORDER BY d.id
                """,(rs,n)->new Document(rs.getObject("id",UUID.class),rs.getObject("file_id",UUID.class),
                rs.getString("original"),rs.getString("format"),rs.getLong("bytes"),rs.getString("sha256"),
                rs.getInt("current_version"),rs.getObject("search_revision",UUID.class),rs.getBoolean("curated"),
                rs.getInt("chunk_size_characters"),rs.getInt("chunk_overlap_characters"),
                rs.getInt("embedding_input_version"),rs.getInt("chunk_count"),rs.getString("embedding_provider"),
                rs.getString("embedding_model"),rs.getInt("embedding_dimensions"),
                rs.getObject("valid_from",OffsetDateTime.class),rs.getObject("valid_until",OffsetDateTime.class),
                json.readValue(rs.getString("metadata"),new tools.jackson.core.type.TypeReference<Map<String,String>>(){}),
                rs.getBoolean("restricted"),rs.getString("folder"),rs.getString("tag_list").isEmpty()
                        ? List.of() : List.of(rs.getString("tag_list").split(",")),rs.getObject("indexed_version",Integer.class)), id,owner,owner);
        return new Manifest("jarvis-kb-v2",settings,search.settings(owner,id),models.settings(id),docs);
    }

    private void requireIdle(UUID id) {
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT FROM knowledge_document WHERE knowledge_base_id=? AND status IN ('PENDING','PROCESSING'))
                    OR EXISTS(SELECT FROM knowledge_rebuild WHERE knowledge_base_id=? AND status IN ('PENDING','PROCESSING'))
                """,Boolean.class,id,id))) throw CONFLICT.error("请等待索引任务结束或先在任务中心取消");
    }

    private void lock(UUID owner, UUID id) {
        if (db.queryForList("SELECT id FROM knowledge_base WHERE owner_account_id=? AND id=? FOR UPDATE",
                UUID.class,owner,id).isEmpty()) throw MISSING.error("知识库不存在");
    }

    private static void checkPackage(boolean condition) {
        if (!condition) throw INVALID.error("迁移包格式错误、内容不完整或超出安全限制");
    }

    private void write(Manifest manifest,UUID owner, OutputStream output) throws IOException {
        try (var archive=new ZipOutputStream(new BufferedOutputStream(output))) {
            byte[] header=json.writeValueAsBytes(manifest);
            checkPackage(header.length<=8*UNIT && manifest.documents().size()<=5000);
            archive.putNextEntry(new ZipEntry("manifest.json"));
            archive.write(header);
            long[] size={header.length};
            int pos=0;
            for (Document d:manifest.documents()) {
                checkPackage((size[0]+=d.size())<=MAX_EXPANDED);
                archive.putNextEntry(new ZipEntry("original/"+pos));
                try (var source=files.openDownload(owner,d.fileId()).content()) {
                    if (source.transferTo(archive)!=d.size()) throw CONFLICT.error("原文件发生变化，请重试");
                }
                archive.putNextEntry(new ZipEntry("index/"+pos));
                var out=new DataOutputStream(archive);
                int[] count={0};
                db.query(connection->{
                    var statement=connection.prepareStatement("""
                            SELECT content,heading_path,page_number,sheet_name,cell_range,disabled,embedding::text
                            FROM knowledge_document_chunk WHERE document_id=? ORDER BY chunk_index
                            """);
                    statement.setObject(1,d.id());
                    statement.setFetchSize(32);
                    return statement;
                },(RowCallbackHandler)row->{
                    var item=new Piece(row.getString(1),row.getString(2),row.getObject(3,Integer.class),
                            row.getString(4),row.getString(5),row.getBoolean(6),row.getString(7));
                    byte[] data=json.writeValueAsBytes(item);
                    checkPackage((size[0]+=data.length+4)<=MAX_EXPANDED && data.length<=UNIT);
                    try {
                        out.writeInt(data.length);
                        out.write(data);
                        count[0]++;
                    } catch(IOException e) { throw new UncheckedIOException(e); }
                });
                checkPackage(count[0]==d.chunks());
                pos++;
            }
        }
    }

    /** 保存当前原件、设置和索引快照。 */
    @Override
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Snapshot create(UUID owner, Create body) {
        UUID id=body.knowledgeBaseId();
        if (body.label()==null || body.label().isBlank() || body.label().length()>100 || body.label().indexOf(0)>=0) {
            throw INVALID.error("版本说明须为 1 至 100 字");
        }
        lock(owner,id);
        requireIdle(id);
        var manifest=capture(owner,id);
        return temporary(path->{
            try (var output=Files.newOutputStream(path)) {
                write(manifest,owner,output);
            }
            UUID key=db.queryForObject("""
                    INSERT INTO kb_snapshot(owner_account_id,knowledge_base_id,label,manifest,size_bytes)
                    VALUES (?,?,?,?::jsonb,?) RETURNING id
                    """,UUID.class,owner,id,body.label().strip(),json.writeValueAsString(manifest),Files.size(path));
            try (var input=Files.newInputStream(path)) {
                int part=0;
                for (byte[] data;(data=input.readNBytes(UNIT)).length>0;) {
                    db.update("INSERT INTO kb_snapshot_part VALUES (?,?,?)",key,part++,data);
                }
            }
            policy.audit(owner,"创建快照",id.toString(),key.toString());
            return db.queryForObject(SNAPSHOTS+" AND id=?",this::snapshot,owner,id,key);
        });
    }

    private Manifest previous(UUID owner,UUID library,UUID version) {
        var values=db.queryForList("SELECT manifest::text FROM kb_snapshot WHERE owner_account_id=? AND knowledge_base_id=? AND id=?",
                String.class,owner,library,version);
        if (values.isEmpty()) throw MISSING.error("快照不存在");
        return json.readValue(values.getFirst(),Manifest.class);
    }

    private UUID revision(Manifest value) {
        return UUID.nameUUIDFromBytes(json.writeValueAsBytes(value));
    }

    /** 对比目标版本与当前知识库。 */
    @Override
    public Diff diff(UUID owner, UUID knowledgeBaseId, UUID versionId) {
        var live=capture(owner,knowledgeBaseId);
        var saved=previous(owner,knowledgeBaseId,versionId);
        var current=live.documents().stream().collect(Collectors.toMap(Document::id,Function.identity()));
        var added=new ArrayList<String>();
        var changed=new ArrayList<String>();
        for (var d:saved.documents()) {
            var existing=current.remove(d.id());
            if (existing==null) added.add(d.name());
            else if (!existing.equals(d)) changed.add(d.name());
        }
        boolean different=!live.config().equals(saved.config()) || !live.search().equals(saved.search())
                || !live.intelligence().equals(saved.intelligence());
        return new Diff(revision(live),different,added,current.values().stream().map(Document::name).sorted().toList(),changed);
    }

    /** 删除未发布版本。 */
    @Override
    @Transactional
    public void remove(UUID owner, UUID knowledgeBaseId, UUID versionId) {
        lock(owner,knowledgeBaseId);
        if (db.update("DELETE FROM kb_snapshot WHERE owner_account_id=? AND knowledge_base_id=? AND id=? AND NOT published",
                owner,knowledgeBaseId,versionId)!=1) throw CONFLICT.error("该版本不存在或是当前发布版本");
        policy.audit(owner,"删除快照",knowledgeBaseId.toString(),versionId.toString());
    }

    private void download(UUID version, OutputStream output) {
        db.query(connection->{
            var statement=connection.prepareStatement("SELECT content FROM kb_snapshot_part WHERE snapshot_id=? ORDER BY sequence_no");
            statement.setObject(1,version);
            statement.setFetchSize(2);
            return statement;
        },(RowCallbackHandler)rs->{
            try { output.write(rs.getBytes(1)); } catch(IOException e) { throw new UncheckedIOException(e); }
        });
    }

    /** 先完整构建再发送，避免构建异常时返回残缺的包。 */
    @Override
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public void exportPackage(UUID owner, UUID knowledgeBaseId, UUID versionId, OutputStream output) {
        if (versionId!=null) {
            policy.require(owner,"kb:versions");
            previous(owner,knowledgeBaseId,versionId);
            download(versionId,output);
            return;
        }
        requireIdle(libraries.find(owner,knowledgeBaseId).id());
        temporary(path->{
            try (var stream=Files.newOutputStream(path)) {
                write(capture(owner,knowledgeBaseId),owner,stream);
            }
            Files.copy(path,output);
            return null;
        });
    }

    private interface FileAction<T> {
        /** 在自动清理的临时文件上执行操作。 */
        T run(Path path) throws IOException;
    }

    private static <T> T temporary(FileAction<T> action) {
        try {
            Path path=Files.createTempFile("jarvis-version-", ".tmp");
            try { return action.run(path); }
            finally { Files.deleteIfExists(path); }
        } catch (IOException | UncheckedIOException failure) {
            throw UNAVAILABLE.error("无法读写知识库版本文件");
        }
    }

    /** 回滚或发布快照到当前库。 */
    @Override
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Restored apply(UUID owner, Apply body) {
        UUID id=body.knowledgeBaseId();
        lock(owner,id);
        requireIdle(id);
        var before=capture(owner,id);
        if (!revision(before).equals(body.revision())) throw CONFLICT.error("内容已变化，请重新查看差异");
        var saved=previous(owner,id,body.versionId());
        Restored result=saved.equals(before)
                ? new Restored(id,before.documents().size(),before.documents().stream().mapToInt(Document::chunks).sum(),List.of())
                : temporary(path->{
            try (var output=Files.newOutputStream(path)) {
                download(body.versionId(),output);
            }
            try (var input=Files.newInputStream(path)) {
                return restore(owner,id,null,input,before);
            }
        });
        db.update("UPDATE kb_snapshot SET published=false WHERE knowledge_base_id=? AND published",id);
        if (body.publish()) db.update("UPDATE kb_snapshot SET published=true WHERE id=?",body.versionId());
        policy.audit(owner,body.publish()?"发布知识库版本":"回滚知识库版本",id.toString(),body.versionId().toString());
        return result;
    }

    /** 对外来压缩包按顺序读取，所有文件、文档与切片使用新的归属标识。 */
    @Override
    @Transactional
    public Restored importPackage(UUID owner,String name,InputStream input) {
        if (name==null || name.isBlank()) throw INVALID.error("请填写导入后的知识库名称");
        return restore(owner,null,name,input,null);
    }

    private static void next(ZipInputStream input,String name) throws IOException {
        ZipEntry entry=input.getNextEntry();
        checkPackage(entry!=null && !entry.isDirectory() && entry.getName().equals(name));
    }

    private Restored restore(UUID owner,UUID libraryId,String newName,InputStream input,Manifest before) {
        boolean trusted=libraryId!=null;
        try (var zip=new ZipInputStream(new BufferedInputStream(input))) {
            next(zip,"manifest.json");
            byte[] header=zip.readNBytes(8*UNIT+1);
            checkPackage(header.length<=8*UNIT);
            var source=json.readValue(header,Manifest.class);
            checkPackage(source!=null && ("jarvis-kb-v2".equals(source.format()) || "jarvis-kb-v1".equals(source.format()))
                    && source.documents()!=null && source.documents().stream().noneMatch(Objects::isNull)
                    && source.documents().size()<=5000 && source.config()!=null && source.search()!=null);
            var config=source.config();
            var warnings=new ArrayList<String>();
            var existing=new HashMap<UUID,Document>();
            UUID library;
            boolean review=trusted && Boolean.TRUE.equals(db.queryForObject("SELECT kb_review_required(?)",Boolean.class,libraryId));
            boolean protectedLibrary=review || trusted && Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS (SELECT FROM kb_processing WHERE knowledge_base_id=? AND sensitive_mode IN ('MASK','BLOCK'))
                    """,Boolean.class,libraryId));
            if (trusted) {
                library=libraryId;
                if (protectedLibrary) {
                    policy.require(owner,"kb:rebuild");
                    if (source.documents().stream().anyMatch(Document::curated)) {
                        throw CONFLICT.error("目标版本包含人工切片，不能直接发布到已开启审核或敏感保护的库");
                    }
                    warnings.add(review?"已按当前审核规则恢复原件，需重新提交审核。":"已按当前敏感保护规则重新排队，旧索引不会直接发布。");
                }
                // 先保留未换原件的文档标识和权限。引用变化时独立创建原件，不覆盖其他库。
                var incoming=source.documents().stream().collect(Collectors.toMap(Document::id,Function.identity()));
                for (var old:before.documents()) {
                    var d=incoming.get(old.id());
                    if (d!=null && d.sameFile(old)) {
                        existing.put(d.id(),old);
                        db.update("DELETE FROM knowledge_document_chunk WHERE document_id=?",old.id());
                        db.update("UPDATE knowledge_document SET chunk_count=0 WHERE id=?",old.id());
                    } else {
                        membership.unlink(owner,library,old.id());
                    }
                }
                libraries.update(owner,library,config,null);
            } else {
                var settings=new KnowledgeBaseRequest(newName,config.embeddingProvider(),config.embeddingModel(),
                        config.embeddingDimensions(),config.chunkSizeCharacters(),config.chunkOverlapCharacters());
                library=libraries.create(owner,settings,List.of()).id();
                libraries.update(owner,library,settings,false);
            }
            int pos=0, count=0, mismatched=0;
            long size=header.length;
            var remap=new HashMap<UUID,UUID>();
            for (Document d:source.documents()) {
                checkPackage(d!=null && d.id()!=null && !remap.containsKey(d.id()) && d.size()>0 && d.size()<=200L*UNIT
                        && d.chunks()>=0 && d.chunks()<=12000 && d.length()>=1 && d.overlap()>=0 && d.overlap()<d.length()
                        && (d.start()==null || d.end()==null || d.start().isBefore(d.end()))
                        && (size+=d.size())<=MAX_EXPANDED);
                // 旧包没有记录索引来源版本。初版原件不存在更早版本，替换过的原件必须重新处理。
                boolean proven=d.indexedVersion()!=null ? d.indexedVersion()==d.version()
                        : "jarvis-kb-v1".equals(source.format()) && d.version()==1;
                boolean reprocess=protectedLibrary || d.chunks()>0 && !proven;
                if (!protectedLibrary && reprocess) {
                    if (d.curated()) throw CONFLICT.error("无法核对人工切片与原件版本，请使用重新发布后的迁移包");
                    if (trusted) policy.require(owner,"kb:rebuild");
                    mismatched++;
                }
                next(zip,"original/"+pos);
                UUID document=temporary(path->{
                    try (var out=Files.newOutputStream(path)) {
                        byte[] buffer=new byte[65536];
                        long received=0;
                        for (int n;(n=zip.read(buffer))!=-1;) {
                            checkPackage((received+=n)<=d.size());
                            out.write(buffer,0,n);
                        }
                        checkPackage(received==d.size());
                    }
                    if (existing.containsKey(d.id())) return d.id();
                    UUID file=null;
                    if (trusted) {
                        var original=db.queryForList("""
                                SELECT id FROM knowledge_file WHERE id=? AND owner_account_id=? AND current_version=?
                                AND file_name=? AND sha256 IS NOT DISTINCT FROM ?
                                AND folder=? AND tag_list=? FOR UPDATE
                                """,UUID.class,d.fileId(),owner,d.version(),d.name(),d.hash(),
                                Objects.toString(d.folder(),""),d.tags()==null?"":String.join(",",d.tags()));
                        if (!original.isEmpty()) file=original.getFirst();
                    }
                    if (file==null) {
                        try (var raw=Files.newInputStream(path)) {
                            var uploaded=files.upload(owner,d.name(),d.size(),raw);
                            checkPackage(d.hash()==null || d.hash().equals(uploaded.sha256()));
                            file=uploaded.id();
                            if (d.folder()!=null && !d.folder().isEmpty() || d.tags()!=null && !d.tags().isEmpty()) {
                                files.organize(owner,new FileRevision.Organize(file,d.folder(),d.tags()));
                            }
                        }
                    }
                    return membership.link(owner,library,file,null,d.length(),d.overlap()).id();
                });
                remap.put(d.id(),document);
                if (d.restricted() || trusted && !existing.containsKey(d.id())) {
                    db.update("INSERT INTO collaboration_restriction(document_id) VALUES (?) ON CONFLICT DO NOTHING",document);
                }
                next(zip,"index/"+pos++);
                var data=new DataInputStream(zip);
                if (d.chunks() > 0) {
                    checkPackage(d.dimensions()>0 && d.dimensions()<=16000 && d.model()!=null && d.model().length()<=256
                            && (d.inputVersion()==1 || d.inputVersion()==2)
                            && ("ollama".equals(d.provider()) || "openai-compatible".equals(d.provider())));
                }
                for (int i=0;i<d.chunks();i++) {
                    int length=data.readInt();
                    checkPackage(length>0 && length<=UNIT && (size+=length+4)<=MAX_EXPANDED);
                    byte[] bytes=data.readNBytes(length);
                    checkPackage(bytes.length==length);
                    if (!reprocess) {
                        insert(document,d.dimensions(),i,json.readValue(bytes,Piece.class));
                        count++;
                    }
                }
                checkPackage(zip.read()==-1);
                db.update("""
                        UPDATE knowledge_document SET valid_from=?,valid_until=?,metadata=?::jsonb,curated=?,
                        chunk_size_characters=?,chunk_overlap_characters=?,search_revision=?,
                        index_stage=null,index_total_chunks=null,index_processed_chunks=0,attempt_count=0,
                        last_error=null,paused=false,index_progress_at=now(),claim_id=null,lease_until=null
                        WHERE id=? AND knowledge_base_id=?
                        """,d.start(),d.end(),json.writeValueAsString(KnowledgeSearchFilters.normalizeMetadata(d.metadata())),
                        d.curated(),d.length(),d.overlap(),trusted?d.revision():UUID.randomUUID(),document,library);
                if (reprocess) {
                    db.update("""
                            UPDATE knowledge_document SET indexed_at=null,indexed_version=null,chunk_count=null,
                              approved_version=null,review_note=null,review_state=?,status='PENDING',
                              embedding_provider=?,embedding_model=?,embedding_dimensions=?,embedding_input_version=2,
                              search_revision=gen_random_uuid(),next_attempt_at=now() WHERE id=? AND knowledge_base_id=?
                            """,review?"DRAFT":"APPROVED",config.embeddingProvider(),config.embeddingModel(),
                            config.embeddingDimensions(),document,library);
                } else if (d.chunks()>0) {
                    db.update("""
                            UPDATE knowledge_document SET indexed_at=now(),status='READY',chunk_count=?,
                                embedding_provider=?,embedding_model=?,embedding_dimensions=?,embedding_input_version=?,
                                next_attempt_at=null WHERE id=? AND knowledge_base_id=?
                            """,d.chunks(),d.provider(),d.model(),d.dimensions(),d.inputVersion(),document,library);
                } else {
                    db.update("""
                            UPDATE knowledge_document SET status='PENDING',indexed_at=null,indexed_version=null,chunk_count=null,
                              next_attempt_at=now() WHERE id=? AND knowledge_base_id=?
                            """,document,library);
                }
            }
            checkPackage(zip.getNextEntry()==null);
            if (mismatched>0) warnings.add(mismatched+" 份原件无法核对历史索引版本，已忽略旧切片并重新排队。");
            var filters=source.search().filters();
            if (filters!=null && filters.documentIds()!=null && filters.documentIds().stream().anyMatch(Objects::isNull)) {
                throw INVALID.error("迁移包的文档筛选条件无效");
            }
            if (filters!=null && filters.documentIds()!=null && !filters.documentIds().isEmpty()) {
                filters=new KnowledgeSearchFilters(filters.documentIds().stream().map(id->remap.getOrDefault(id,
                        new UUID(0L,0L))).toList(),filters.tags(),filters.formats(),filters.from(),filters.to(),filters.metadata());
            }
            search.saveSettings(owner,new KnowledgeSearchSettings(library,source.search().strategy(),filters));
            var ai=source.intelligence();
            if (ai!=null) {
                if (!trusted && (ai.chatModelId()!=null || ai.visionModelId()!=null || ai.ocrModelId()!=null || ai.rerankModelId()!=null)) {
                    warnings.add("请在目标库重新选择聊天、重排、OCR 和视觉模型，避免将文档自动发送到不同服务");
                }
                models.saveSettings(owner,new Intelligence(library,trusted?ai.chatModelId():null,
                        trusted?ai.rerankModelId():null,trusted?ai.visionModelId():null,trusted?ai.ocrModelId():null,
                        trusted && ai.rewrite(),ai.semantic(),ai.semanticThreshold(),ai.parentChildren(),ai.incremental()));
            }
            if (trusted && existing.size()<source.documents().size()) warnings.add("重新加入的文档默认仅库主可读，请核对文档权限");
            return new Restored(library,source.documents().size(),count,warnings);
        } catch (IOException | tools.jackson.core.JacksonException | IllegalArgumentException e) {
            throw INVALID.error("无法解析迁移包，请使用完整的 Jarvis ZIP 归档");
        }
    }

    private void insert(UUID document,int dimensions,int index,Piece data) {
        checkPackage(data!=null && data.content()!=null && !data.content().isBlank() && data.content().indexOf(0)<0
                && data.vector()!=null && data.vector().startsWith("[") && data.vector().endsWith("]")
                && (data.page()==null || data.page()>0));
        String[] values=data.vector().substring(1,data.vector().length()-1).split(",",dimensions+1);
        checkPackage(values.length==dimensions);
        float[] vector=new float[dimensions];
        double norm=0;
        for (int i=0;i<dimensions;i++) {
            vector[i]=Float.parseFloat(values[i]);
            checkPackage(Float.isFinite(vector[i]));
            norm+=(double)vector[i]*vector[i];
        }
        checkPackage(norm>0);
        var row=new KnowledgeDocumentChunkEntity();
        row.setDocumentId(document);
        row.setChunkIndex(index);
        row.setContent(data.content());
        row.setHeadingPath(data.heading());
        row.setPageNumber(data.page());
        row.setSheetName(data.sheet());
        row.setCellRange(data.range());
        row.setEmbedding(vector);
        row.setDisabled(data.disabled());
        chunks.insert(row);
    }
}
