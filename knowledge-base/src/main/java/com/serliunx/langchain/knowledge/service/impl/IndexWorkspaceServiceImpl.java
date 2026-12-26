package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.*;
import com.serliunx.langchain.knowledge.dto.IndexWorkspace.*;
import com.serliunx.langchain.knowledge.entity.*;
import com.serliunx.langchain.knowledge.index.*;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import com.serliunx.langchain.knowledge.mapper.*;
import com.serliunx.langchain.knowledge.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

import java.util.*;
import java.io.*;

/**
 * 在账号和知识库范围内处理批量维护、文档切片和索引迁移。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class IndexWorkspaceServiceImpl implements IndexWorkspaceService {
    private final KnowledgeBaseMapper bases;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeDocumentChunkMapper chunks;
    private final KnowledgeRebuildMapper rebuilds;
    private final KnowledgeIndexSettingsResolver settings;
    private final KnowledgeDocumentChunker chunker;
    private final IndexIntelligence intelligence;
    private final com.serliunx.langchain.knowledge.index.DocumentProcessing processing;
    private final KnowledgeEmbeddingClient embedding;
    private final WorkloadService workload;
    private final KnowledgeDocumentMembershipService membership;
    private final KnowledgeDocumentService documentService;
    private final TransactionTemplate transaction;

    @Value("${spring.servlet.multipart.max-file-size:200MB}")
    private DataSize maxSize;
    @Value("${jarvis.knowledge.index.max-chunks-per-document:12000}")
    private int maxChunks;

    /** 在同一事务内引用、移除或重新排队选中的文档，任一失败则整体回滚。 */
    @Override
    @Transactional
    public int batch(UUID owner, Batch request) {
        if (request.ids() == null || request.ids().isEmpty() || request.ids().size() > 100
                || request.ids().stream().anyMatch(Objects::isNull)) throw invalid("请提供 1 至 100 个标识");
        var library = library(owner, request.knowledgeBaseId(), true);
        var ids = request.ids().stream().distinct().sorted().toList();
        for (var id : ids) {
            switch (Objects.toString(request.action(), "")) {
                case "LINK" -> membership.link(owner, library.getId(), id, null, null, null);
                case "UNLINK" -> membership.unlink(owner, library.getId(), id);
                case "RETRY", "REINDEX" -> {
                    if ("RETRY".equals(request.action()) && !"FAILED".equals(document(library.getId(), id, true).getStatus())) {
                        throw conflict("重试仅适用于失败文档");
                    }
                    documentService.reindex(owner, library.getId(), id);
                }
                default -> throw invalid("未知批量操作");
            }
        }
        return ids.size();
    }

    /** 返回切片维护页，支持在文档内按正文搜索。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Editor editor(UUID owner, UUID libraryId, UUID documentId, PageQuery page, String term) {
        library(owner, libraryId, false);
        var doc = document(libraryId, documentId, false);
        var found = chunks.selectPage(new Page<>(page.page(), page.size()),
                Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                        .select(KnowledgeDocumentChunkEntity.class, field -> !field.getProperty().equals("embedding"))
                        .eq(KnowledgeDocumentChunkEntity::getDocumentId, documentId)
                        .apply(term != null && !term.isBlank(), "strpos(lower(content),lower({0}))>0", term)
                        .orderByAsc(KnowledgeDocumentChunkEntity::getChunkIndex));
        return new Editor(doc.getSearchRevision(), Boolean.TRUE.equals(doc.getCurated()), new PageResult<>(
                found.getRecords().stream().map(c -> new Piece(c.getId(),c.getChunkIndex(),c.getContent(),
                        c.getHeadingPath(),c.getPageNumber(),c.getSheetName(),c.getCellRange(),c.getDisabled())).toList(),
                found.getCurrent(), found.getSize(), found.getTotal()));
    }

    /** 在事务外生成向量，提交时重新校验账号、发布状态与编辑版本。 */
    @Override
    public void edit(UUID owner, Edit request) {
        var base = library(owner, request.knowledgeBaseId(), false);
        var doc = editable(request, false);
        String action = Objects.toString(request.action(), "");
        if (!Set.of("ADD","EDIT","MERGE","DELETE","DISABLE","ENABLE","EMBED","RESET").contains(action)) {
            throw invalid("不支持的切片操作");
        }
        var piece = new KnowledgeDocumentChunkEntity();
        piece.setDocumentId(doc.getId());
        if (!"ADD".equals(action) && !"RESET".equals(action)) {
            piece = chunks.selectOne(Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                    .eq(KnowledgeDocumentChunkEntity::getDocumentId, doc.getId())
                    .eq(KnowledgeDocumentChunkEntity::getId, request.chunkId()));
            if (piece == null) throw invalid("找不到该切片");
        }
        if (action.equals("ADD") || action.equals("EDIT")) {
            piece.setContent(request.content());
            piece.setHeadingPath(Objects.toString(request.headingPath(), "").strip());
        }
        if ("ADD".equals(action)) {
            if (doc.getChunkCount() >= maxChunks) throw invalid("已达到单文档切片上限");
            piece.setChunkIndex(doc.getChunkCount());
            piece.setDisabled(false);
        }
        if ("MERGE".equals(action)) {
            var next = chunks.selectOne(Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                    .eq(KnowledgeDocumentChunkEntity::getDocumentId, doc.getId())
                    .eq(KnowledgeDocumentChunkEntity::getChunkIndex, piece.getChunkIndex() + 1));
            if (next == null) throw invalid("已是最后一片");
            if (!Objects.equals(next.getPageNumber(), piece.getPageNumber())
                    || !Objects.equals(next.getCellRange(), piece.getCellRange())
                    || !Objects.equals(next.getSheetName(), piece.getSheetName())
                    || !Objects.equals(next.getDisabled(), piece.getDisabled())) {
                throw invalid("仅可合并位置和启用状态一致的相邻切片");
            }
            piece.setContent(mergeContent(piece.getContent(), next.getContent(), doc.getChunkOverlapCharacters()));
        }
        if (Set.of("ADD","EDIT","MERGE","EMBED").contains(action)) {
            if (piece.getContent() == null || piece.getContent().isBlank()
                    || piece.getContent().indexOf(0) >= 0 || piece.getContent().length() > 32000
                    || (piece.getHeadingPath() != null && (piece.getHeadingPath().length() > 1024
                        || piece.getHeadingPath().indexOf(0) >= 0))) throw invalid("正文须为 1 至 32000 字符，标题最多 1024 字符");
            processing.validateEdit(base.getId(),piece,action);
            var profile = settings.resolve(doc.getEmbeddingProvider(), doc.getEmbeddingModel(), doc.getEmbeddingDimensions(),
                    null, null, settings.forKnowledgeBase(base)).embeddingProfile();
            try {
                String input = KnowledgeEmbeddingInput.document(doc.getEmbeddingInputVersion(), profile.model(),
                        piece.getHeadingPath(), piece.getContent());
                piece.setEmbedding(workload.manual(owner, () -> embedding.embed(profile, List.of(input)).getFirst()));
            } catch (KnowledgeEmbeddingException ex) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE, ex.getMessage());
            }
        }
        if ("ENABLE".equals(action)) processing.validateEdit(base.getId(),piece,action);
        var prepared = piece;
        transaction.executeWithoutResult(status -> {
            library(owner, request.knowledgeBaseId(), true);
            processing.requireApprovedInput(request.knowledgeBaseId(),action);
            var current = editable(request, true);
            if (!action.equals("EMBED")) rebuilds.archive(current.getId(), action);
            if (action.equals("RESET")) {
                documents.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                        .eq(KnowledgeDocumentEntity::getId, current.getId())
                        .set(KnowledgeDocumentEntity::getCurated, false).setSql("search_revision=gen_random_uuid()"));
                documentService.reindex(owner, current.getKnowledgeBaseId(), current.getId());
                return;
            }
            int count = current.getChunkCount();
            if (action.equals("ADD")) {
                chunks.insert(prepared);
                count++;
            } else if (!action.equals("DELETE")) {
                if (action.equals("DISABLE") || action.equals("ENABLE")) prepared.setDisabled(action.equals("DISABLE"));
                if (chunks.updateById(prepared) != 1) throw conflict("切片已变化，请刷新");
            }
            if (action.equals("DELETE") || action.equals("MERGE")) {
                if (count <= 1) throw invalid("请保留至少一个切片，或禁用该切片");
                int index = prepared.getChunkIndex() + (action.equals("MERGE") ? 1 : 0);
                int deleted = chunks.delete(Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                        .eq(KnowledgeDocumentChunkEntity::getDocumentId, doc.getId())
                        .eq(KnowledgeDocumentChunkEntity::getChunkIndex, index));
                if (deleted != 1) throw conflict("切片已变化，请刷新");
                chunks.update(Wrappers.<KnowledgeDocumentChunkEntity>lambdaUpdate()
                        .eq(KnowledgeDocumentChunkEntity::getDocumentId, doc.getId())
                        .gt(KnowledgeDocumentChunkEntity::getChunkIndex, index).setSql("chunk_index=chunk_index-1"));
                count--;
            }
            documents.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                    .eq(KnowledgeDocumentEntity::getId, doc.getId())
                    .set(!action.equals("EMBED"), KnowledgeDocumentEntity::getCurated, true)
                    .set(KnowledgeDocumentEntity::getChunkCount, count)
                    .set(KnowledgeDocumentEntity::getIndexProcessedChunks, count)
                    .set(KnowledgeDocumentEntity::getIndexTotalChunks, count)
                    .setSql("search_revision=gen_random_uuid(),index_progress_at=now()"));
        });
    }

    /** 按知识库目标参数预览同一解析器的切分结果，不保存输入。 */
    @Override
    public PageResult<TextChunk> preview(UUID owner, UUID id, String name, InputStream source, Integer size,
                                         Integer overlap, boolean smart, PageQuery page) {
        var config = settings.resolve(null,null,null,size,overlap,settings.forKnowledgeBase(library(owner,id,false)));
        try {
            String format = KnowledgeFileServiceImpl.inferFormat(Objects.toString(name, ""));
            int limit = KnowledgeDocumentInput.limit(maxSize);
            if (smart) processing.requireApprovedInput(id,"PREVIEW");
            var all = smart ? workload.manual(owner, () -> intelligence.preview(owner,id,config,source,format,limit))
                    : processing.preview(owner,id,source,format,limit,config);
            int offset = (int)Math.min(all.size(), (long)(page.page()-1)*page.size());
            return new PageResult<>(all.subList(offset, Math.min(all.size(), offset+page.size())), page.page(),page.size(),all.size());
        } catch (KnowledgeDocumentChunker.InvalidDocumentException e) {
            throw invalid(e.getMessage());
        } catch (KnowledgeEmbeddingException e) {
            throw ModelApiCode.UNAVAILABLE.error(e.getMessage());
        } catch (IOException | UncheckedIOException e) {
            throw invalid("无法读取预览文件");
        }
    }

    /** 锁定库并保存整个文档集合的版本快照。 */
    @Override
    @Transactional
    public Job migrate(UUID owner, Migration request) {
        var base = library(owner,request.knowledgeBaseId(),true);
        var target = settings.resolve(request.embeddingProvider(), request.embeddingModel(), request.embeddingDimensions(),
                request.chunkSizeCharacters(), request.chunkOverlapCharacters(), settings.forKnowledgeBase(base));
        if (rebuilds.exists(Wrappers.<KnowledgeRebuildEntity>lambdaQuery()
                .eq(KnowledgeRebuildEntity::getKnowledgeBaseId,base.getId())
                .in(KnowledgeRebuildEntity::getStatus,"PENDING","PROCESSING"))
                || documents.exists(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,base.getId())
                .and(q -> q.in(KnowledgeDocumentEntity::getStatus,"PENDING","PROCESSING")
                        .or().notIn(KnowledgeDocumentEntity::getReviewState,"PUBLISHED","APPROVED")))) {
            throw conflict("请先完成文档审核与索引，并解除归档或移除已归档文档");
        }
        var job = new KnowledgeRebuildEntity();
        job.setKnowledgeBaseId(base.getId());
        job.setRevision(base.getSearchRevision());
        job.setProvider(target.embeddingProvider());
        job.setModel(target.embeddingModel());
        job.setDimensions(target.embeddingDimensions());
        job.setChunkSize(target.chunkSizeCharacters());
        job.setChunkOverlap(target.chunkOverlapCharacters());
        job.setResetChunking(Boolean.TRUE.equals(request.resetChunking()));
        rebuilds.insert(job);
        int total = rebuilds.snapshot(job);
        if (total == 0) throw invalid("空知识库请直接在设置中修改模型");
        rebuilds.update(Wrappers.<KnowledgeRebuildEntity>lambdaUpdate().eq(KnowledgeRebuildEntity::getId,job.getId())
                .set(KnowledgeRebuildEntity::getTotal,total));
        return response(rebuilds.selectById(job.getId()), base.getName());
    }

    /** 分页获取该账号的整库迁移进度。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<Job> jobs(UUID owner, UUID id, PageQuery page) {
        var result = rebuilds.selectPage(new Page<>(page.page(),page.size()), Wrappers.<KnowledgeRebuildEntity>lambdaQuery()
                .apply("knowledge_base_id IN (SELECT id FROM knowledge_base WHERE owner_account_id={0})",owner)
                .eq(id != null,KnowledgeRebuildEntity::getKnowledgeBaseId,id)
                .orderByDesc(KnowledgeRebuildEntity::getCreatedAt,KnowledgeRebuildEntity::getId));
        var libraryIds = result.getRecords().stream().map(KnowledgeRebuildEntity::getKnowledgeBaseId).distinct().toList();
        var names = new HashMap<UUID, String>();
        if (!libraryIds.isEmpty()) {
            bases.selectList(Wrappers.<KnowledgeBaseEntity>lambdaQuery()
                    .select(KnowledgeBaseEntity::getId, KnowledgeBaseEntity::getName)
                    .eq(KnowledgeBaseEntity::getOwnerAccountId, owner).in(KnowledgeBaseEntity::getId, libraryIds))
                    .forEach(base -> names.put(base.getId(), base.getName()));
        }
        return new PageResult<>(result.getRecords().stream().map(job -> response(job, names.get(job.getKnowledgeBaseId()))).toList(),
                result.getCurrent(),result.getSize(),result.getTotal());
    }

    private static Job response(KnowledgeRebuildEntity r, String name) {
        return new Job(r.getId(), r.getKnowledgeBaseId(), name, r.getStatus(),r.getModel(),r.getDimensions(),
                r.getProcessed(),r.getTotal(),r.getError(),r.getCreatedAt(),r.getUpdatedAt());
    }

    private KnowledgeBaseEntity library(UUID owner, UUID id, boolean lock) {
        var row = bases.selectOne(Wrappers.<KnowledgeBaseEntity>lambdaQuery().eq(KnowledgeBaseEntity::getId,id)
                .eq(KnowledgeBaseEntity::getOwnerAccountId, owner).last(lock,"FOR UPDATE"));
        if (row == null) throw new ApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,"知识库不存在");
        return row;
    }

    private KnowledgeDocumentEntity document(UUID libraryId, UUID id, boolean lock) {
        var row = documents.selectOne(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,libraryId).eq(KnowledgeDocumentEntity::getId,id)
                .last(lock,"FOR UPDATE"));
        if (row == null) throw new ApiException(HttpStatus.NOT_FOUND, KnowledgeDocumentApiCode.DOCUMENT_NOT_FOUND,"文档不存在");
        return row;
    }

    // 只移除与本次切片配置完全相符的重叠前缀，手工改写后不猜测较短的重叠。
    static String mergeContent(String left, String right, Integer overlap) {
        if (overlap != null && overlap > 0) {
            int count = Math.min(overlap, left.codePointCount(0, left.length()));
            String tail = left.substring(left.offsetByCodePoints(left.length(), -count));
            if (!tail.isEmpty() && right.startsWith(tail) && right.length() > tail.length()) {
                return left + right.substring(tail.length());
            }
        }
        return left + "\n" + right;
    }

    private KnowledgeDocumentEntity editable(Edit request, boolean lock) {
        var doc = document(request.knowledgeBaseId(), request.documentId(), lock);
        if (!Objects.equals(doc.getSearchRevision(),request.revision())
                || ("RESET".equals(request.action()) && !Boolean.TRUE.equals(doc.getCurated()))
                || !"PUBLISHED".equals(doc.getReviewState())
                || !("READY".equals(doc.getStatus()) || ("RESET".equals(request.action()) && "FAILED".equals(doc.getStatus())))) {
            throw conflict("索引尚未就绪或数据已变化，请刷新后操作");
        }
        return doc;
    }

    private static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, CommonApiCode.CONFLICT, message);
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }
}
