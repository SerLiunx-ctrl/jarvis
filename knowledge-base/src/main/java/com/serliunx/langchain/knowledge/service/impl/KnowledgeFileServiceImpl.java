package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileReference;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileResponse;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeFileMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeFileApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeFileService;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 校验文件归属，协调账号文件的存储、引用查询和生命周期。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Service
public class KnowledgeFileServiceImpl implements KnowledgeFileService {

    private static final Set<String> FORMATS = Set.of("TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF");
    private static final String OWNED_REFERENCE = """
            SELECT 1 FROM knowledge_document document
            JOIN knowledge_base kb ON kb.id = document.knowledge_base_id
            WHERE document.file_id = knowledge_file.id AND kb.owner_account_id = knowledge_file.owner_account_id
            """;

    private final KnowledgeFileMapper fileMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeDocumentStorage storage;

    /**
     * 创建协调账号文件元数据与内容的服务。
     *
     * @param fileMapper 账号文件访问组件
     * @param documentMapper 知识库成员数据访问组件
     * @param storage 原文件存储组件
     */
    public KnowledgeFileServiceImpl(KnowledgeFileMapper fileMapper, KnowledgeDocumentMapper documentMapper,
                                    KnowledgeDocumentStorage storage) {
        this.fileMapper = fileMapper;
        this.documentMapper = documentMapper;
        this.storage = storage;
    }

    /**
     * 校验并保存原文件，数据库事务回滚时清理已写入的内容。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional
    public KnowledgeFileResponse upload(UUID ownerAccountId, String originalFilename, long sizeBytes, InputStream content) {
        if (sizeBytes < 1 || content == null) {
            throw invalidFile("文档内容不能为空");
        }
        String name = validatedName(originalFilename);
        var file = new KnowledgeFileEntity();
        file.setOwnerAccountId(ownerAccountId);
        file.setFileName(name);
        file.setFormat(inferFormat(name));
        file.setSizeBytes(sizeBytes);
        file.setStorageBucket(storage.uploadBucket());
        fileMapper.insert(file);
        if (file.getId() == null) {
            throw new IllegalStateException("数据库未返回新文件标识");
        }
        storage.storeFile(ownerAccountId, file.getId(), sizeBytes, content, file.getFormat(), file.getStorageBucket());
        return toResponse(requireOwnedFile(ownerAccountId, file.getId(), false), List.of());
    }

    /**
     * 在数据库中筛选并分页查询当前账号名下的文件及其引用。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeFileResponse> list(UUID ownerAccountId, String name, String format, Boolean referenced,
                                                PageQuery pagination) {
        String term = name == null || name.isBlank() ? null : name.strip();
        String targetFormat = format == null || format.isBlank() ? null : format.strip().toUpperCase(Locale.ROOT);
        if (targetFormat != null && !FORMATS.contains(targetFormat)) {
            throw invalidRequest("文件格式筛选须为 TXT、MARKDOWN、DOC、DOCX、XLS、XLSX 或 PDF");
        }
        var page = fileMapper.selectPage(new Page<>(pagination.page(), pagination.size()), ownedBy(ownerAccountId)
                .apply(term != null, "strpos(lower(file_name), lower({0})) > 0", term)
                .eq(targetFormat != null, KnowledgeFileEntity::getFormat, targetFormat)
                .exists(Boolean.TRUE.equals(referenced), OWNED_REFERENCE)
                .notExists(Boolean.FALSE.equals(referenced), OWNED_REFERENCE)
                .orderByDesc(KnowledgeFileEntity::getCreatedAt, KnowledgeFileEntity::getId));
        var references = references(ownerAccountId, page.getRecords().stream().map(KnowledgeFileEntity::getId).toList());
        var rows = page.getRecords().stream()
                .map(file -> toResponse(file, references.getOrDefault(file.getId(), List.of())))
                .toList();
        return new PageResult<>(rows, page.getCurrent(), page.getSize(), page.getTotal());
    }

    /**
     * 查询当前账号的文件，在一致的数据库快照中读取引用。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeFileResponse find(UUID ownerAccountId, UUID fileId) {
        var file = requireOwnedFile(ownerAccountId, fileId, false);
        return toResponse(file, references(ownerAccountId, List.of(fileId)).getOrDefault(fileId, List.of()));
    }

    /**
     * 锁定文件后同步修改文件资料和知识库成员中的文件名。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeFileResponse rename(UUID ownerAccountId, UUID fileId, String fileName) {
        if (fileId == null) {
            throw invalidRequest("文件标识不能为空");
        }
        String name = validatedName(fileName);
        requireOwnedFile(ownerAccountId, fileId, true);
        fileMapper.update(Wrappers.<KnowledgeFileEntity>lambdaUpdate()
                .eq(KnowledgeFileEntity::getOwnerAccountId, ownerAccountId)
                .eq(KnowledgeFileEntity::getId, fileId)
                .set(KnowledgeFileEntity::getFileName, name)
                .setSql("updated_at = clock_timestamp()"));
        documentMapper.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .eq(KnowledgeDocumentEntity::getFileId, fileId)
                .ne(KnowledgeDocumentEntity::getFileName, name)
                .set(KnowledgeDocumentEntity::getFileName, name)
                .setSql("search_revision = gen_random_uuid()"));
        return find(ownerAccountId, fileId);
    }

    /**
     * 校验账号归属并打开文件内容流。
     *
     * {@inheritDoc}
     */
    @Override
    public Download openDownload(UUID ownerAccountId, UUID fileId) {
        var file = requireOwnedFile(ownerAccountId, fileId, false);
        try {
            return new Download(file.getFileName(), file.getSizeBytes(), storage.openFile(ownerAccountId, fileId,
                    file.getLegacyKnowledgeBaseId(), file.getStorageBucket()));
        } catch (NoSuchFileException exception) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeFileApiCode.FILE_NOT_FOUND, "文件内容不存在");
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                    "文件内容暂不可用", exception);
        }
    }

    /**
     * 对文件加排他锁后检查引用，成功删除资料时安排内容清理。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(UUID ownerAccountId, UUID fileId) {
        var file = requireOwnedFile(ownerAccountId, fileId, true);
        if (documentMapper.exists(Wrappers.<KnowledgeDocumentEntity>lambdaQuery().eq(KnowledgeDocumentEntity::getFileId,
                fileId))) {
            throw new KnowledgeApiException(HttpStatus.CONFLICT, KnowledgeFileApiCode.FILE_REFERENCED,
                    "文件仍被知识库引用，请先移除引用");
        }
        fileMapper.delete(ownedBy(ownerAccountId).eq(KnowledgeFileEntity::getId, fileId));
        storage.deleteFileAfterCommit(ownerAccountId, fileId, file.getLegacyKnowledgeBaseId(), file.getStorageBucket());
    }

    private KnowledgeFileEntity requireOwnedFile(UUID ownerAccountId, UUID fileId, boolean lock) {
        var query = ownedBy(ownerAccountId).eq(KnowledgeFileEntity::getId, fileId);
        if (lock) {
            query.last("FOR UPDATE");
        }
        var file = fileMapper.selectOne(query);
        if (file == null) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeFileApiCode.FILE_NOT_FOUND, "文件不存在");
        }
        return file;
    }

    private Map<UUID, List<KnowledgeFileReference>> references(UUID ownerAccountId, List<UUID> fileIds) {
        if (fileIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<KnowledgeFileReference>> references = new HashMap<>();
        for (var row : fileMapper.selectReferences(ownerAccountId, fileIds)) {
            var reference = new KnowledgeFileReference(row.knowledgeBaseId(), row.name(), row.documentId(), row.status());
            references.computeIfAbsent(row.fileId(), ignored -> new ArrayList<>()).add(reference);
        }
        return references;
    }

    private static LambdaQueryWrapper<KnowledgeFileEntity> ownedBy(UUID ownerAccountId) {
        return Wrappers.<KnowledgeFileEntity>lambdaQuery().eq(KnowledgeFileEntity::getOwnerAccountId, ownerAccountId);
    }

    private static KnowledgeFileResponse toResponse(KnowledgeFileEntity file, List<KnowledgeFileReference> references) {
        return new KnowledgeFileResponse(file.getId(), file.getFileName(), file.getFormat(), file.getSizeBytes(),
                file.getCreatedAt(), file.getUpdatedAt(), references.size(), List.copyOf(references));
    }

    private static String validatedName(String originalFilename) {
        if (originalFilename == null || !UTF_8.newEncoder().canEncode(originalFilename)
                || originalFilename.codePoints().anyMatch(Character::isISOControl)) {
            throw invalidFile("文档文件名无效");
        }
        int separator = Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\'));
        String name = originalFilename.substring(separator + 1);
        if (name.isBlank() || name.equals(".") || name.equals("..")) {
            throw invalidFile("文档文件名无效");
        }
        return name;
    }

    private static String inferFormat(String name) {
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (extension) {
            case "txt" -> "TXT";
            case "md", "markdown" -> "MARKDOWN";
            case "doc" -> "DOC";
            case "docx" -> "DOCX";
            case "xls" -> "XLS";
            case "xlsx" -> "XLSX";
            case "pdf" -> "PDF";
            default -> throw new KnowledgeApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    KnowledgeDocumentApiCode.UNSUPPORTED_FORMAT, "仅支持 TXT、Markdown、DOC、DOCX、XLS、XLSX 和 PDF 文档");
        };
    }

    private static KnowledgeApiException invalidRequest(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    private static KnowledgeApiException invalidFile(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, KnowledgeDocumentApiCode.INVALID_FILE, message);
    }
}
