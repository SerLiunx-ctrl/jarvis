package com.serliunx.langchain.knowledge.storage;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentApiCode;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * 保存与读取本地或 S3 原文件，并随数据库事务的提交或回滚清理对应文件。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Slf4j
@Component
public class KnowledgeDocumentStorage {

    private static final int BUFFER_SIZE = 8192;

    private final Path rootDirectory;
    private final String uploadBucket;
    private final S3Client s3Client;

    /**
     * 初始化本地目录和可选的 S3 存储桶。
     *
     * @param directory 用于保存账号文件和历史文档的根目录
     * @param bucket 接收新文件的存储桶，空白时保存到本地
     * @param client 框架提供的 S3 客户端，可用于读取之前保存的对象
     */
    public KnowledgeDocumentStorage(@Value("${jarvis.knowledge.document-storage-path}") String directory,
                                    @Value("${jarvis.knowledge.document-storage-bucket:}") String bucket,
                                    Optional<S3Client> client) {
        rootDirectory = Path.of(directory).toAbsolutePath().normalize();
        uploadBucket = bucket.isBlank() ? null : bucket.strip();
        s3Client = client.orElse(null);
        if (uploadBucket != null && s3Client == null) {
            throw new IllegalStateException("使用知识库对象存储须启用 S3 客户端");
        }
    }

    /**
     * 获取新文件的存储桶，供文件资料记录上传时的存储位置。
     *
     * @return 对象存储桶名称，使用本地存储时为 {@code null}
     */
    public String uploadBucket() {
        return uploadBucket;
    }

    /**
     * 将原文件写入临时文件，校验后保存到目标位置，并在事务回滚时清理。
     *
     * @param ownerAccountId 文件所属账号标识
     * @param fileId 账号文件标识
     * @param sizeBytes 文件的预期字节数
     * @param content 由调用方关闭的文件内容流
     * @param format 文档格式，决定文本编码校验或 Word 文件头校验
     * @param bucket 持久化的目标存储桶，为 {@code null} 时保存到本地
     * @throws KnowledgeApiException 内容为空、字节数不符或文档内容与声明格式不符时抛出
     * @throws ApiException 无法写入对象存储时抛出
     * @throws UncheckedIOException 文件系统操作失败时抛出
     * @throws IllegalStateException 没有活动事务时抛出
     */
    public void storeFile(UUID ownerAccountId, UUID fileId, long sizeBytes, InputStream content, String format,
                          String bucket) {
        requireTransaction();
        Path directory = payloadDirectory(ownerAccountId, null);
        Path destination = directory.resolve(fileId.toString());
        Path temporaryFile = null;
        try {
            if (bucket == null) {
                prepareDirectory(directory, true);
                temporaryFile = Files.createTempFile(directory, fileId + "-", ".tmp");
            } else {
                temporaryFile = Files.createTempFile("jarvis-knowledge-", ".tmp");
            }
            copyContent(content, sizeBytes, temporaryFile);
            validateFormat(temporaryFile, format);
            if (bucket == null) {
                Files.move(temporaryFile, destination);
                temporaryFile = null;
                onRollback(() -> deleteFile(destination));
            } else {
                storeObject(bucket, objectKey(ownerAccountId, fileId, null), temporaryFile, format);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("保存知识库原文件失败", exception);
        } finally {
            if (temporaryFile != null) {
                deleteFile(temporaryFile);
            }
        }
    }

    /**
     * 打开账号文件，兼容迁移前原文档的存储位置。
     *
     * @param ownerAccountId 文件所属账号标识
     * @param fileId 待读取的账号文件标识
     * @param legacyKnowledgeBaseId 历史存储路径使用的知识库标识，新文件为 {@code null}
     * @param bucket 原文件所在的对象存储桶，为 {@code null} 时从本地读取
     * @return 由调用方关闭的原文件输入流
     * @throws NoSuchFileException 原文件不存在时抛出
     * @throws IOException 本地或对象存储读取失败时抛出
     */
    public InputStream openFile(UUID ownerAccountId, UUID fileId, UUID legacyKnowledgeBaseId, String bucket)
            throws IOException {
        if (bucket != null) {
            String key = objectKey(ownerAccountId, fileId, legacyKnowledgeBaseId);
            if (s3Client == null) {
                throw new IOException("对象存储客户端未启用");
            }
            try {
                return s3Client.getObject(request -> request.bucket(bucket).key(key));
            } catch (NoSuchKeyException exception) {
                throw new NoSuchFileException(key);
            } catch (SdkException exception) {
                throw new IOException("读取对象存储失败", exception);
            }
        }
        Path directory = payloadDirectory(ownerAccountId, legacyKnowledgeBaseId);
        Path file = directory.resolve(fileId.toString());
        if (!prepareDirectory(directory, false) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) {
            throw new NoSuchFileException(file.toString());
        }
        return Files.newInputStream(file, NOFOLLOW_LINKS);
    }

    /**
     * 安排在当前事务提交后删除不再引用的账号文件内容。
     *
     * @param ownerAccountId 文件所属账号标识
     * @param fileId 待删除的账号文件标识
     * @param legacyKnowledgeBaseId 历史存储路径使用的知识库标识，新文件为 {@code null}
     * @param bucket 原文件所在的对象存储桶，本地文件为 {@code null}
     * @throws ApiException 需要清理对象但未启用 S3 客户端时抛出
     * @throws IllegalStateException 没有活动事务时抛出
     */
    public void deleteFileAfterCommit(UUID ownerAccountId, UUID fileId, UUID legacyKnowledgeBaseId, String bucket) {
        if (bucket != null) {
            S3Client client = requireS3();
            String key = objectKey(ownerAccountId, fileId, legacyKnowledgeBaseId);
            afterCommit(() -> deleteObject(client, bucket, key));
        } else {
            Path file = payloadDirectory(ownerAccountId, legacyKnowledgeBaseId).resolve(fileId.toString());
            afterCommit(() -> deleteFile(file));
        }
    }

    private void storeObject(String bucket, String key, Path temporaryFile, String format) {
        S3Client client = requireS3();
        // 先安排回滚清理，以处理 PUT 已写入但客户端未收到响应的情况。
        onRollback(() -> deleteObject(client, bucket, key));
        String contentType = switch (format) {
            case "TXT" -> "text/plain; charset=utf-8";
            case "MARKDOWN" -> "text/markdown; charset=utf-8";
            case "DOC" -> "application/msword";
            case "DOCX" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "XLS" -> "application/vnd.ms-excel";
            case "XLSX" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "PDF" -> "application/pdf";
            case "PNG" -> "image/png";
            case "JPEG" -> "image/jpeg";
            case "PPT" -> "application/vnd.ms-powerpoint";
            case "PPTX" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "CSV" -> "text/csv; charset=utf-8";
            case "JSON" -> "application/json";
            // 以纯文本交付标记语言，避免浏览器直接执行脚本或加载外部资源。
            case "XML", "HTML" -> "text/plain; charset=utf-8";
            default -> throw new IllegalArgumentException("文档格式不支持保存");
        };
        try {
            client.putObject(request -> request.bucket(bucket).key(key).contentType(contentType),
                    RequestBody.fromFile(temporaryFile));
        } catch (SdkException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                    "对象存储暂不可用，文档未保存", exception);
        }
    }

    /** 表示账号存储路径下的合法原件，孤立核对仅处理规范 UUID 对象。 */
    public record Stored(UUID id,String bucket,java.time.Instant modified) {}

    /** 查询原件长度，明确不存在时返回负一，网络或权限错误不视作缺失。 */
    public long inspect(UUID owner,UUID object,UUID legacy,String bucket) throws IOException {
        if(bucket!=null) {
            try {
                return requireS3().headObject(r->r.bucket(bucket).key(objectKey(owner,object,legacy))).contentLength();
            } catch(software.amazon.awssdk.services.s3.model.S3Exception e) {
                if(e.statusCode()==404) return -1;
                throw e;
            }
        }
        var directory=payloadDirectory(owner,legacy);
        if(!prepareDirectory(directory,false)) return -1;
        Path path=directory.resolve(object.toString());
        return Files.isRegularFile(path,NOFOLLOW_LINKS)?Files.size(path):-1;
    }

    /** 限定本账号的当前对象目录和存储桶，不扫描其他账号或历史共享目录。 */
    public java.util.List<Stored> objects(UUID owner,int limit) throws IOException {
        var found=new java.util.ArrayList<Stored>();
        var directory=payloadDirectory(owner,null);
        if(prepareDirectory(directory,false)) {
            try(var stream=Files.newDirectoryStream(directory)) {
                for(var entry:stream) {
                    if(!Files.isRegularFile(entry,NOFOLLOW_LINKS)) continue;
                    UUID id=canonicalId(entry.getFileName().toString());
                    if(id!=null) found.add(new Stored(id,null,Files.getLastModifiedTime(entry,NOFOLLOW_LINKS).toInstant()));
                    if(found.size()>=limit) return found;
                }
            }
        }
        if(uploadBucket!=null) {
            var prefix="knowledge-files/"+owner+"/";
            for(var part:requireS3().listObjectsV2Paginator(r->r.bucket(uploadBucket).prefix(prefix).maxKeys(500))) {
                for(var entry:part.contents()) {
                    if(!entry.key().startsWith(prefix)) continue;
                    UUID id=canonicalId(entry.key().substring(prefix.length()));
                    if(id!=null) found.add(new Stored(id,uploadBucket,entry.lastModified()));
                    if(found.size()>=limit) return found;
                }
            }
        }
        return found;
    }

    private static UUID canonicalId(String text) {
        try {
            var id=UUID.fromString(text);
            return id.toString().equals(text)?id:null;
        } catch(IllegalArgumentException ignored) {return null;}
    }

    private S3Client requireS3() {
        if (s3Client == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                    "对象存储客户端未启用");
        }
        return s3Client;
    }

    private static String objectKey(UUID ownerAccountId, UUID fileId, UUID legacyKnowledgeBaseId) {
        return legacyKnowledgeBaseId == null
                ? "knowledge-files/" + ownerAccountId + "/" + fileId
                : "knowledge-documents/" + legacyKnowledgeBaseId + "/" + fileId;
    }

    private static void deleteObject(S3Client client, String bucket, String key) {
        try {
            client.deleteObject(request -> request.bucket(bucket).key(key));
        } catch (SdkException exception) {
            log.warn("清理知识库对象失败，存储桶 {}，对象 {}，异常类型 {}", bucket, key,
                    exception.getClass().getSimpleName());
        }
    }

    private Path payloadDirectory(UUID ownerAccountId, UUID legacyKnowledgeBaseId) {
        return legacyKnowledgeBaseId == null
                ? rootDirectory.resolve("files").resolve(ownerAccountId.toString())
                : rootDirectory.resolve(legacyKnowledgeBaseId.toString());
    }

    private static void copyContent(InputStream content, long sizeBytes, Path destination) throws IOException {
        long copied = 0;
        var buffer = new byte[BUFFER_SIZE];
        try (var output = Files.newOutputStream(destination)) {
            for (int bytesRead; (bytesRead = content.read(buffer)) != -1; ) {
                if (bytesRead > sizeBytes - copied) {
                    throw invalidFile("文档内容大小与声明不符");
                }
                output.write(buffer, 0, bytesRead);
                copied += bytesRead;
            }
        }
        if (copied == 0) {
            throw invalidFile("文档内容不能为空");
        }
        if (copied != sizeBytes) {
            throw invalidFile("文档内容大小与声明不符");
        }
    }

    private static void validateFormat(Path file, String format) throws IOException {
        switch (format) {
            case "TXT", "MARKDOWN", "CSV", "JSON", "XML", "HTML" -> validateText(file);
            case "DOC", "XLS", "PPT" -> validateBinaryHeader(file, format, FileMagic.OLE2);
            case "DOCX", "XLSX", "PPTX" -> validateBinaryHeader(file, format, FileMagic.OOXML);
            case "PDF" -> validateBinaryHeader(file, format, FileMagic.PDF);
            case "PNG", "JPEG" -> {
                byte[] signature = java.util.HexFormat.of().parseHex(format.equals("PNG") ? "89504e470d0a1a0a" : "ffd8ff");
                try (var input = Files.newInputStream(file)) {
                    if (!java.util.Arrays.equals(signature, input.readNBytes(signature.length))) {
                        throw invalidFile("图片内容与格式不符");
                    }
                }
            }
            default -> throw new IllegalArgumentException("文档格式不支持保存");
        }
    }

    private static void validateBinaryHeader(Path file, String format, FileMagic expected) throws IOException {
        FileMagic actual = FileMagic.valueOf(file.toFile());
        if (actual != expected) {
            String message = "文档内容与 " + format + " 格式不符";
            if (expected == FileMagic.OOXML && actual == FileMagic.OLE2) {
                message += "，或文档已加密";
            }
            throw invalidFile(message);
        }
    }

    private static void validateText(Path file) throws IOException {
        var buffer = new char[BUFFER_SIZE];
        try (var reader = Files.newBufferedReader(file, UTF_8)) {
            for (int charsRead; (charsRead = reader.read(buffer)) != -1; ) {
                for (int index = 0; index < charsRead; index++) {
                    if (buffer[index] == '\0') {
                        throw invalidText();
                    }
                }
            }
        } catch (CharacterCodingException exception) {
            throw invalidText();
        }
    }

    private static boolean prepareDirectory(Path directory, boolean create) throws IOException {
        Path current = directory.getRoot();
        for (Path component : directory) {
            current = current.resolve(component);
            if (create && Files.notExists(current, NOFOLLOW_LINKS)) {
                try {
                    Files.createDirectory(current);
                } catch (FileAlreadyExistsException ignored) {
                    // 另一次上传可能已创建目录，下面会核对路径类型。
                }
            }
            if (Files.notExists(current, NOFOLLOW_LINKS)) {
                return false;
            }
            if (!Files.isDirectory(current, NOFOLLOW_LINKS)) {
                throw new IOException("文档存储路径包含非目录或符号链接");
            }
        }
        return true;
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("文档存储操作须在事务中执行");
        }
    }

    private static void onRollback(Runnable cleanup) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /**
             * 根据事务完成状态决定是否撤销文件写入。
             *
             * @param status 事务最终状态
             */
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    cleanup.run();
                }
            }
        });
    }

    private static void afterCommit(Runnable cleanup) {
        requireTransaction();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /**
             * 在元数据删除已提交后执行原文件清理。
             */
            @Override
            public void afterCommit() {
                cleanup.run();
            }
        });
    }

    private static void deleteFile(Path file) {
        try {
            if (prepareDirectory(file.getParent(), false)) {
                Files.deleteIfExists(file);
            }
        } catch (IOException exception) {
            log.warn("清理知识库文件失败 {}", file, exception);
        }
    }

    private static KnowledgeApiException invalidFile(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, KnowledgeDocumentApiCode.INVALID_FILE, message);
    }

    private static KnowledgeApiException invalidText() {
        return invalidFile("文档必须使用 UTF-8 编码且不能包含空字符");
    }
}
