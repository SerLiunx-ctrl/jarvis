package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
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
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.serliunx.langchain.knowledge.dto.FileRevision;
import com.serliunx.langchain.knowledge.mapper.KnowledgeFileVersionMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileVersionEntity;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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

    private static final Set<String> FORMATS = Set.of("TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML");
    private static final String OWNED_REFERENCE = """
            SELECT 1 FROM knowledge_document document
            JOIN knowledge_base kb ON kb.id = document.knowledge_base_id
            WHERE document.file_id = knowledge_file.id AND kb.owner_account_id = knowledge_file.owner_account_id
            """;

    private final KnowledgeFileMapper fileMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeDocumentStorage storage;
    private final KnowledgeFileVersionMapper versions;
    private final ResourceUsageService usage;

    /**
     * 创建协调账号文件元数据与内容的服务。
     *
     * @param fileMapper 账号文件访问组件
     * @param documentMapper 知识库成员数据访问组件
     * @param storage 原文件存储组件
     * @param versions 文件版本数据访问组件
     * @param usage 账号文件数和存储容量预占服务
     */
    public KnowledgeFileServiceImpl(KnowledgeFileMapper fileMapper, KnowledgeDocumentMapper documentMapper,
                                    KnowledgeDocumentStorage storage, KnowledgeFileVersionMapper versions,
                                    ResourceUsageService usage) {
        this.usage = usage;
        this.versions = versions;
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
        file.setId(UUID.randomUUID());
        file.setOwnerAccountId(ownerAccountId);
        file.setFileName(name);
        file.setFormat(inferFormat(name));
        file.setSizeBytes(sizeBytes);
        file.setStorageBucket(storage.uploadBucket());
        usage.reserveFile(ownerAccountId, file.getId(), sizeBytes, true);
        file.setSha256(store(ownerAccountId, file.getId(), sizeBytes, content, file.getFormat()));
        fileMapper.insert(file);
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
                                          String folder, String tag, String sha256, PageQuery pagination) {
        return list(ownerAccountId, name, format, referenced, folder, tag, sha256, pagination, "createdAt", "desc");
    }

    /**
     * 按校验后的排序字段在数据库中排序，再执行分页。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeFileResponse> list(UUID ownerAccountId, String name, String format, Boolean referenced,
                                                String folder, String tag, String sha256, PageQuery pagination,
                                                String sortBy, String sortOrder) {
        String term = name == null || name.isBlank() ? null : name.strip();
        String targetFormat = format == null || format.isBlank() ? null : format.strip().toUpperCase(Locale.ROOT);
        if (targetFormat != null && !FORMATS.contains(targetFormat)) {
            throw invalidRequest("文件格式筛选须为 TXT、MARKDOWN、DOC、DOCX、XLS、XLSX、PDF、PNG、JPEG、PPT、PPTX、CSV、JSON、XML、HTML");
        }
        if (!"asc".equalsIgnoreCase(sortOrder) && !"desc".equalsIgnoreCase(sortOrder)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "排序方向仅支持 asc 和 desc");
        }
        SFunction<KnowledgeFileEntity, ?> column = switch (sortBy) {
            case "fileName" -> KnowledgeFileEntity::getFileName;
            case "format" -> KnowledgeFileEntity::getFormat;
            case "sizeBytes" -> KnowledgeFileEntity::getSizeBytes;
            case "createdAt" -> KnowledgeFileEntity::getCreatedAt;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "不支持此排序字段");
        };
        var page = fileMapper.selectPage(new Page<>(pagination.page(), pagination.size()), ownedBy(ownerAccountId)
                .apply(term != null, "strpos(lower(file_name), lower({0})) > 0", term)
                .eq(targetFormat != null, KnowledgeFileEntity::getFormat, targetFormat)
                .eq(folder != null, KnowledgeFileEntity::getFolder, folder)
                .eq(sha256 != null, KnowledgeFileEntity::getSha256, sha256)
                .apply(tag != null && !tag.isBlank(), "{0} = ANY(tags)", tag)
                .exists(Boolean.TRUE.equals(referenced), OWNED_REFERENCE)
                .notExists(Boolean.FALSE.equals(referenced), OWNED_REFERENCE)
                .orderBy(true, "asc".equalsIgnoreCase(sortOrder), column)
                .orderByDesc(KnowledgeFileEntity::getId));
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
        return openDownload(ownerAccountId,fileId,null);
    }

    /** 先核对所有者，再按指定的文件版本返回原始字节流。 */
    @Override
    public Download openDownload(UUID ownerAccountId, UUID fileId, Integer version) {
        var file = requireOwnedFile(ownerAccountId, fileId, false);
        try {
            if (version != null && !version.equals(file.getCurrentVersion())) {
                var old=versions.selectOne(Wrappers.<KnowledgeFileVersionEntity>lambdaQuery()
                        .eq(KnowledgeFileVersionEntity::getFileId,fileId)
                        .eq(KnowledgeFileVersionEntity::getVersion,version));
                if(old==null) throw new KnowledgeApiException(HttpStatus.NOT_FOUND,KnowledgeFileApiCode.FILE_NOT_FOUND,"文件版本不存在");
                return new Download(old.getFileName(),old.getSizeBytes(),storage.openFile(ownerAccountId,old.getObjectId(),
                        old.getLegacyKnowledgeBaseId(),old.getStorageBucket()));
            }
            return new Download(file.getFileName(), file.getSizeBytes(), storage.openFile(ownerAccountId, file.storageId(),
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
        var objects = new java.util.HashSet<UUID>();
        objects.add(file.storageId());
        for (var old : versions.selectList(Wrappers.<KnowledgeFileVersionEntity>lambdaQuery()
                .eq(KnowledgeFileVersionEntity::getFileId, fileId))) {
            if (objects.add(old.getObjectId())) {
                storage.deleteFileAfterCommit(ownerAccountId, old.getObjectId(), old.getLegacyKnowledgeBaseId(), old.getStorageBucket());
            }
        }
        fileMapper.delete(ownedBy(ownerAccountId).eq(KnowledgeFileEntity::getId, fileId));
        storage.deleteFileAfterCommit(ownerAccountId, file.storageId(), file.getLegacyKnowledgeBaseId(), file.getStorageBucket());
    }

    private String store(UUID owner, UUID objectId, long size, InputStream content, String format) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            storage.storeFile(owner, objectId, size, new DigestInputStream(content, digest), format, storage.uploadBucket());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("文件摘要算法不可用", exception);
        }
    }

    /** 保留文件标识，更新版本并使引用重新索引。 */
    @Override
    @Transactional
    public KnowledgeFileResponse replace(UUID owner, UUID fileId, String originalFilename, long size, InputStream content) {
        var file = requireOwnedFile(owner, fileId, true);
        if (size <= 0 || content == null || !file.getFormat().equals(inferFormat(validatedName(originalFilename)))) {
            throw invalidFile("版本替换需要相同格式的非空文件");
        }
        UUID objectId = UUID.randomUUID();
        usage.reserveFile(owner, objectId, size, false);
        String digest = store(owner, objectId, size, content, file.getFormat());
        if (digest.equals(file.getSha256())) {
            storage.deleteFileAfterCommit(owner, objectId, null, storage.uploadBucket());
            return find(owner, fileId);
        }
        return switchVersion(file, objectId, size, digest, storage.uploadBucket(), null);
    }

    /** 分页返回已归档的版本，不暴露存储位置。 */
    @Override
    @Transactional(readOnly = true)
    public PageResult<FileRevision> versions(UUID owner, UUID fileId, PageQuery query) {
        requireOwnedFile(owner, fileId, false);
        var page = versions.selectPage(new Page<>(query.page(), query.size()),
                Wrappers.<KnowledgeFileVersionEntity>lambdaQuery().eq(KnowledgeFileVersionEntity::getFileId, fileId)
                        .orderByDesc(KnowledgeFileVersionEntity::getVersion));
        return new PageResult<>(page.getRecords().stream().map(row -> new FileRevision(row.getVersion(),
                row.getFileName(), row.getSizeBytes(), row.getSha256(), row.getCreatedAt())).toList(),
                page.getCurrent(), page.getSize(), page.getTotal());
    }

    /** 回滚使用历史内容生成新版本，不修改旧对象。 */
    @Override
    @Transactional
    public KnowledgeFileResponse restore(UUID owner, FileRevision.Restore request) {
        var file = requireOwnedFile(owner, request.fileId(), true);
        var version = versions.selectOne(Wrappers.<KnowledgeFileVersionEntity>lambdaQuery()
                .eq(KnowledgeFileVersionEntity::getFileId, file.getId())
                .eq(KnowledgeFileVersionEntity::getVersion, request.version()));
        if (version == null) throw invalidRequest("历史版本不存在");
        return switchVersion(file, version.getObjectId(), version.getSizeBytes(), version.getSha256(),
                version.getStorageBucket(), version.getLegacyKnowledgeBaseId());
    }

    private KnowledgeFileResponse switchVersion(KnowledgeFileEntity file, UUID objectId, long size, String digest,
                                                String bucket, UUID legacy) {
        var version = new KnowledgeFileVersionEntity();
        version.setFileId(file.getId());
        version.setFileName(file.getFileName());
        version.setSizeBytes(file.getSizeBytes());
        version.setVersion(file.getCurrentVersion());
        version.setSha256(file.getSha256());
        version.setObjectId(file.storageId());
        version.setLegacyKnowledgeBaseId(file.getLegacyKnowledgeBaseId());
        version.setStorageBucket(file.getStorageBucket());
        versions.insert(version);
        int next = file.getCurrentVersion() + 1;
        fileMapper.update(Wrappers.<KnowledgeFileEntity>lambdaUpdate()
                .eq(KnowledgeFileEntity::getOwnerAccountId, file.getOwnerAccountId())
                .eq(KnowledgeFileEntity::getId, file.getId())
                .set(KnowledgeFileEntity::getCurrentVersion, next)
                .set(KnowledgeFileEntity::getObjectId, objectId)
                .set(KnowledgeFileEntity::getSizeBytes, size)
                .set(KnowledgeFileEntity::getStorageBucket, bucket)
                .set(KnowledgeFileEntity::getLegacyKnowledgeBaseId, legacy)
                .set(KnowledgeFileEntity::getSha256, digest).setSql("updated_at = clock_timestamp()"));
        var rows = documentMapper.selectList(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getFileId, file.getId()).orderByAsc(KnowledgeDocumentEntity::getId)
                .last("FOR UPDATE"));
        if (rows.stream().anyMatch(row -> Boolean.TRUE.equals(row.getCurated()))) {
            throw new ApiException(HttpStatus.CONFLICT, CommonApiCode.CONFLICT, "有引用包含人工维护的切片，请先确认恢复自动切片再替换文件");
        }
        documentMapper.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .eq(KnowledgeDocumentEntity::getFileId, file.getId())
                .set(KnowledgeDocumentEntity::getSourceVersion, next)
                .set(KnowledgeDocumentEntity::getSizeBytes, size)
                .set(KnowledgeDocumentEntity::getStorageBucket, bucket)
                .setSql("""
                        search_revision = gen_random_uuid(), status = 'PENDING', attempt_count = 0,
                        next_attempt_at = now(), claim_id = null, lease_until = null, last_error = null,
                        index_processed_chunks = 0, index_total_chunks = null, index_stage = null, index_progress_at = now()
                        """));
        return find(file.getOwnerAccountId(), file.getId());
    }

    /** 保存逻辑目录与标准化标签，并刷新该文件的所有检索版本。 */
    @Override
    @Transactional
    public KnowledgeFileResponse organize(UUID owner, FileRevision.Organize request) {
        var file = requireOwnedFile(owner, request.fileId(), true);
        String folder = request.folder() == null ? "" : request.folder().strip();
        var tags = new java.util.LinkedHashSet<String>();
        if (request.tags() != null) {
            for (String raw : request.tags()) {
                if (raw == null || raw.isBlank() || raw.length() > 48 || raw.contains(",")
                        || raw.codePoints().anyMatch(Character::isISOControl)) throw invalidRequest("标签无效或超过 48 个字符");
                tags.add(raw.strip());
            }
        }
        if (tags.size() > 20 || folder.length() > 160 || folder.codePoints().anyMatch(Character::isISOControl)
                || (!folder.isEmpty() && java.util.Arrays.stream(folder.split("/", -1))
                        .anyMatch(part -> part.isBlank() || part.equals(".") || part.equals("..")))) {
            throw invalidRequest("最多设置 20 个标签，文件夹不能含空路径且长度不能超过 160");
        }
        fileMapper.update(Wrappers.<KnowledgeFileEntity>lambdaUpdate()
                .eq(KnowledgeFileEntity::getId, file.getId()).eq(KnowledgeFileEntity::getOwnerAccountId, owner)
                .set(KnowledgeFileEntity::getFolder, folder)
                .set(KnowledgeFileEntity::getTagList, String.join(",", tags)).setSql("updated_at = clock_timestamp()"));
        documentMapper.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .eq(KnowledgeDocumentEntity::getFileId, file.getId()).setSql("search_revision = gen_random_uuid()"));
        return find(owner, file.getId());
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
                file.getCreatedAt(), file.getUpdatedAt(), references.size(), List.copyOf(references),
                file.getFolder(), file.getTagList().isEmpty() ? List.of() : List.of(file.getTagList().split(",")),
                file.getCurrentVersion(), file.getSha256());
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

    static String inferFormat(String name) {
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
            case "png" -> "PNG";
            case "jpg", "jpeg" -> "JPEG";
            case "ppt", "pptx", "csv", "json", "xml" -> extension.toUpperCase(Locale.ROOT);
            case "html", "htm" -> "HTML";
            default -> throw new KnowledgeApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    KnowledgeDocumentApiCode.UNSUPPORTED_FORMAT, "仅支持 TXT、Markdown、DOC、DOCX、XLS、XLSX、PDF、PNG、JPEG、PPT、PPTX、CSV、JSON、XML、HTML 文档");
        };
    }

    /** 按固定顺序锁定并删除未被引用的文件，物理内容在整个批次提交后清理。 */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteBatch(UUID ownerAccountId, List<UUID> fileIds) {
        if (fileIds == null || fileIds.isEmpty() || fileIds.size() > 100 || fileIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw invalidRequest("每次请选择 1 至 100 份原文件");
        }
        for (var id : fileIds.stream().distinct().sorted().toList()) {
            delete(ownerAccountId, id);
        }
    }

    private static KnowledgeApiException invalidRequest(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    private static KnowledgeApiException invalidFile(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, KnowledgeDocumentApiCode.INVALID_FILE, message);
    }
}
