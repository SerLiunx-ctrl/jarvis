package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentIndexProgress;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexStage;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentMembershipService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 校验知识库归属，管理文档元数据、文件引用与索引任务。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Service
public class KnowledgeDocumentServiceImpl implements KnowledgeDocumentService {

    private static final Set<String> FORMATS = Set.of("TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML");
    private static final Set<String> INDEX_STATUSES = Set.of("PENDING", "PROCESSING", "READY", "FAILED");

    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeDocumentMembershipService membership;

    /**
     * 创建知识库文档管理服务。
     *
     * @param knowledgeBaseService 用于核对知识库归属的服务
     * @param documentMapper 文档元数据访问组件
     * @param membership 负责关联文件与知识库的服务
     */
    public KnowledgeDocumentServiceImpl(KnowledgeBaseService knowledgeBaseService,
                                        KnowledgeDocumentMapper documentMapper,
                                        KnowledgeDocumentMembershipService membership) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentMapper = documentMapper;
        this.membership = membership;
    }

    /**
     * 使用所属知识库的设置上传文档，并保存写入索引所需的设置快照。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param originalFilename 上传时提供的原始文件名
     * @param sizeBytes 文件的字节数
     * @param content 由调用方关闭的文档内容流
     * @return 已保存的文档元数据
     * @throws KnowledgeApiException 知识库不可访问、文档无效或格式不受支持时抛出
     * @throws IllegalStateException 数据库未返回新文档标识时抛出
     */
    @Override
    public KnowledgeDocumentResponse upload(UUID ownerAccountId, UUID knowledgeBaseId, String originalFilename,
                                            long sizeBytes, InputStream content) {
        return upload(ownerAccountId, knowledgeBaseId, originalFilename, sizeBytes, content, null, null);
    }

    /**
     * 校验上传和切片参数，保存原文件、文档元数据和本次使用的索引设置快照。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param originalFilename 上传时提供的原始文件名
     * @param sizeBytes 文件的字节数
     * @param content 由调用方关闭的文档内容流
     * @param chunkSizeCharacters 文档级切片大小，为 {@code null} 时继承知识库设置
     * @param chunkOverlapCharacters 文档级重叠字符数，为 {@code null} 时继承知识库设置
     * @return 已保存的文档元数据和有效索引设置
     * @throws KnowledgeApiException 知识库不可访问、文档无效或格式不受支持时抛出
     * @throws ApiException 文档级切片设置无效时抛出
     * @throws IllegalStateException 数据库未返回新文档标识时抛出
     */
    @Override
    public KnowledgeDocumentResponse upload(UUID ownerAccountId, UUID knowledgeBaseId, String originalFilename,
                                            long sizeBytes, InputStream content, Integer chunkSizeCharacters,
                                            Integer chunkOverlapCharacters) {
        return membership.upload(ownerAccountId, knowledgeBaseId, originalFilename, sizeBytes, content,
                chunkSizeCharacters, chunkOverlapCharacters);
    }

    /**
     * 将账号文件加入知识库，使用当前知识库的有效索引设置。
     *
     * {@inheritDoc}
     */
    @Override
    public KnowledgeDocumentResponse link(UUID ownerAccountId, UUID knowledgeBaseId, UUID fileId,
                                          Integer chunkSizeCharacters, Integer chunkOverlapCharacters) {
        return membership.link(ownerAccountId, knowledgeBaseId, fileId, null, chunkSizeCharacters,
                chunkOverlapCharacters);
    }

    /**
     * 校验知识库归属，在数据库中筛选并分页查询文档元数据。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeDocumentResponse> list(UUID ownerAccountId, UUID knowledgeBaseId, PageQuery pagination,
                                               String name, String format, String status) {
        return list(ownerAccountId, knowledgeBaseId, pagination, name, format, status, "createdAt", "desc");
    }

    /**
     * 按校验后的排序字段在数据库中排序，再执行分页。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeDocumentResponse> list(UUID ownerAccountId, UUID knowledgeBaseId, PageQuery pagination,
                                                      String name, String format, String status,
                                                String sortBy, String sortOrder) {
        knowledgeBaseService.find(ownerAccountId, knowledgeBaseId);
        String term = name == null || name.isBlank() ? null : name.strip();
        String targetFormat = format == null || format.isBlank() ? null : format.strip().toUpperCase(Locale.ROOT);
        String targetStatus = status == null || status.isBlank() ? null : status.strip().toUpperCase(Locale.ROOT);
        if (term != null && term.indexOf('\0') >= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "搜索词不能包含空字符");
        }
        if (targetFormat != null && !FORMATS.contains(targetFormat)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "文档格式筛选须为 TXT、MARKDOWN、DOC、DOCX、XLS、XLSX、PDF、PNG、JPEG、PPT、PPTX、CSV、JSON、XML、HTML");
        }
        if (targetStatus != null && !INDEX_STATUSES.contains(targetStatus)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "索引状态筛选须为 PENDING、PROCESSING、READY 或 FAILED");
        }
        if (!"asc".equalsIgnoreCase(sortOrder) && !"desc".equalsIgnoreCase(sortOrder)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "排序方向仅支持 asc 和 desc");
        }
        SFunction<KnowledgeDocumentEntity, ?> column = switch (sortBy) {
            case "fileName" -> KnowledgeDocumentEntity::getFileName;
            case "format" -> KnowledgeDocumentEntity::getFormat;
            case "sizeBytes" -> KnowledgeDocumentEntity::getSizeBytes;
            case "chunkCount" -> KnowledgeDocumentEntity::getChunkCount;
            case "status" -> KnowledgeDocumentEntity::getStatus;
            case "createdAt" -> KnowledgeDocumentEntity::getCreatedAt;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "不支持此排序字段");
        };
        var page = documentMapper.selectPage(new Page<>(pagination.page(), pagination.size()),
                inKnowledgeBase(knowledgeBaseId)
                        .apply(term != null, "strpos(lower(file_name), lower({0})) > 0", term)
                        .eq(targetFormat != null, KnowledgeDocumentEntity::getFormat, targetFormat)
                        .eq(targetStatus != null, KnowledgeDocumentEntity::getStatus, targetStatus)
                        .orderBy(true, "asc".equalsIgnoreCase(sortOrder), column)
                        .orderByDesc(KnowledgeDocumentEntity::getId));
        var records = page.getRecords().stream().map(KnowledgeDocumentServiceImpl::toResponse).toList();
        return new PageResult<>(records, page.getCurrent(), page.getSize(), page.getTotal());
    }

    /**
     * 校验知识库归属，再按知识库和文档标识查询元数据。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 文档标识
     * @return 文档元数据
     * @throws KnowledgeApiException 当前账号名下没有该知识库或该知识库内没有指定文档时抛出
     */
    @Override
    public KnowledgeDocumentResponse find(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId) {
        knowledgeBaseService.find(ownerAccountId, knowledgeBaseId);
        return findDocument(knowledgeBaseId, documentId);
    }

    /**
     * 原子地将终态文档重新排队并重置尝试次数，保留此前发布的切片。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional
    public KnowledgeDocumentResponse reindex(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId) {
        knowledgeBaseService.find(ownerAccountId, knowledgeBaseId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int changed = documentMapper.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId, knowledgeBaseId)
                .eq(KnowledgeDocumentEntity::getId, documentId)
                .in(KnowledgeDocumentEntity::getStatus, "READY", "FAILED")
                .in(KnowledgeDocumentEntity::getReviewState, "PUBLISHED", "APPROVED")
                .set(KnowledgeDocumentEntity::getStatus, "PENDING")
                .set(KnowledgeDocumentEntity::getAttemptCount, 0)
                .set(KnowledgeDocumentEntity::getNextAttemptAt, now)
                .set(KnowledgeDocumentEntity::getIndexStage, null)
                .set(KnowledgeDocumentEntity::getIndexProcessedChunks, 0)
                .set(KnowledgeDocumentEntity::getIndexTotalChunks, null)
                .set(KnowledgeDocumentEntity::getIndexProgressAt, now)
                .set(KnowledgeDocumentEntity::getClaimId, null)
                .set(KnowledgeDocumentEntity::getLeaseUntil, null)
                .set(KnowledgeDocumentEntity::getLastError, null));
        var document = findDocument(knowledgeBaseId, documentId);
        if (changed == 0) {
            throw new KnowledgeApiException(HttpStatus.CONFLICT, KnowledgeDocumentApiCode.INDEX_ALREADY_QUEUED,
                    "文档已有待处理或正在执行的索引任务");
        }
        return document;
    }

    /**
     * 校验知识库归属，移除匹配的文档引用和索引切片。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 文档标识
     * @throws KnowledgeApiException 当前账号名下没有该知识库或该知识库内没有指定文档时抛出
     */
    @Override
    public void delete(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId) {
        membership.unlink(ownerAccountId, knowledgeBaseId, documentId);
    }

    private KnowledgeDocumentResponse findDocument(UUID knowledgeBaseId, UUID documentId) {
        return Optional.ofNullable(documentMapper.selectOne(inKnowledgeBase(knowledgeBaseId)
                        .eq(KnowledgeDocumentEntity::getId, documentId)))
                .map(KnowledgeDocumentServiceImpl::toResponse)
                .orElseThrow(KnowledgeDocumentServiceImpl::documentNotFound);
    }

    private static LambdaQueryWrapper<KnowledgeDocumentEntity> inKnowledgeBase(UUID knowledgeBaseId) {
        return Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId, knowledgeBaseId);
    }

    static KnowledgeDocumentResponse toResponse(KnowledgeDocumentEntity document) {
        return new KnowledgeDocumentResponse(document.getId(), document.getKnowledgeBaseId(), document.getFileId(),
                document.getFileName(),
                document.getFormat(), document.getSizeBytes(), document.getStatus(), document.getCreatedAt(),
                document.getAttemptCount(), document.getChunkCount(), document.getIndexedAt(), document.getLastError(),
                indexProgress(document),
                document.getEmbeddingProvider(), document.getEmbeddingModel(), document.getEmbeddingDimensions(),
                document.getChunkSizeCharacters(), document.getChunkOverlapCharacters(),
                document.getIndexedVersion(), document.getSourceVersion(),
                document.getIndexedAt() != null && !java.util.Objects.equals(document.getIndexedVersion(),document.getSourceVersion()),
                document.getReviewState(), document.getPriority());
    }

    private static KnowledgeDocumentIndexProgress indexProgress(KnowledgeDocumentEntity document) {
        OffsetDateTime updatedAt = document.getIndexProgressAt();
        if ("PENDING".equals(document.getStatus()) && Boolean.TRUE.equals(document.getPaused())) {
            return new KnowledgeDocumentIndexProgress(KnowledgeIndexStage.PAUSED, 0, null, updatedAt);
        }
        if ("FAILED".equals(document.getStatus()) && "用户已取消".equals(document.getLastError())) {
            return new KnowledgeDocumentIndexProgress(KnowledgeIndexStage.CANCELLED, 0, null, updatedAt);
        }
        return switch (document.getStatus()) {
            case "PENDING" -> new KnowledgeDocumentIndexProgress(KnowledgeIndexStage.QUEUED, 0, null,
                    updatedAt == null ? document.getCreatedAt() : updatedAt);
            case "READY" -> new KnowledgeDocumentIndexProgress(KnowledgeIndexStage.COMPLETED,
                    Optional.ofNullable(document.getChunkCount()).orElse(0), document.getChunkCount(), document.getIndexedAt());
            case "FAILED" -> new KnowledgeDocumentIndexProgress(KnowledgeIndexStage.FAILED,
                    document.getIndexProcessedChunks(), document.getIndexTotalChunks(), updatedAt);
            default -> new KnowledgeDocumentIndexProgress(
                    document.getIndexStage() == null ? KnowledgeIndexStage.PARSING : KnowledgeIndexStage.valueOf(document.getIndexStage()),
                    document.getIndexProcessedChunks(), document.getIndexTotalChunks(), updatedAt);
        };
    }

    private static KnowledgeApiException documentNotFound() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeDocumentApiCode.DOCUMENT_NOT_FOUND, "文档不存在");
    }
}
