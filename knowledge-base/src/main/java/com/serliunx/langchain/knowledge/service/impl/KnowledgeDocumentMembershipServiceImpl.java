package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.entity.KnowledgeBaseEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileEntity;
import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingInput;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexSettings;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexSettingsResolver;
import com.serliunx.langchain.knowledge.mapper.KnowledgeBaseMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeFileMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentMembershipService;
import com.serliunx.langchain.knowledge.service.KnowledgeFileApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeFileService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.util.UUID;

/**
 * 在知识库与账号文件的归属约束下管理文档引用和索引任务。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Service
public class KnowledgeDocumentMembershipServiceImpl implements KnowledgeDocumentMembershipService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeFileMapper fileMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeFileService files;
    private final KnowledgeIndexSettingsResolver settingsResolver;

    /**
     * 创建负责文档引用、文件归属和索引设置的服务。
     *
     * @param knowledgeBaseMapper 知识库访问组件
     * @param fileMapper 文件访问组件
     * @param documentMapper 知识库文档访问组件
     * @param files 账号文件管理服务
     * @param settingsResolver 索引参数解析组件
     */
    public KnowledgeDocumentMembershipServiceImpl(KnowledgeBaseMapper knowledgeBaseMapper, KnowledgeFileMapper fileMapper,
                                                  KnowledgeDocumentMapper documentMapper, KnowledgeFileService files,
                                                  KnowledgeIndexSettingsResolver settingsResolver) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.fileMapper = fileMapper;
        this.documentMapper = documentMapper;
        this.files = files;
        this.settingsResolver = settingsResolver;
    }

    /**
     * 按知识库、文件的顺序加锁后写入引用和待索引文档。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeDocumentResponse link(UUID ownerAccountId, UUID knowledgeBaseId, UUID fileId,
                                          KnowledgeIndexSettings settings, Integer chunkSizeCharacters,
                                          Integer chunkOverlapCharacters) {
        var knowledgeBase = lockKnowledgeBase(ownerAccountId, knowledgeBaseId);
        return attach(knowledgeBase, fileId, settings, chunkSizeCharacters, chunkOverlapCharacters);
    }

    /**
     * 锁定目标知识库后原子保存原文件和知识库引用。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KnowledgeDocumentResponse upload(UUID ownerAccountId, UUID knowledgeBaseId, String fileName, long sizeBytes,
                                            InputStream content, Integer chunkSizeCharacters,
                                            Integer chunkOverlapCharacters) {
        var knowledgeBase = lockKnowledgeBase(ownerAccountId, knowledgeBaseId);
        var file = files.upload(ownerAccountId, fileName, sizeBytes, content);
        return attach(knowledgeBase, file.id(), null, chunkSizeCharacters, chunkOverlapCharacters);
    }

    /**
     * 校验归属后删除文档引用，切片由数据库级联清除。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void unlink(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId) {
        var knowledgeBase = lockKnowledgeBase(ownerAccountId, knowledgeBaseId);
        int changed = documentMapper.delete(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId, knowledgeBaseId)
                .eq(KnowledgeDocumentEntity::getId, documentId));
        if (changed == 0) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeDocumentApiCode.DOCUMENT_NOT_FOUND, "文档不存在");
        }
        touch(knowledgeBase);
    }

    private KnowledgeDocumentResponse attach(KnowledgeBaseEntity knowledgeBase, UUID fileId,
                                             KnowledgeIndexSettings settings, Integer chunkSize, Integer chunkOverlap) {
        if (fileId == null) {
            throw new KnowledgeApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "文件标识不能为空");
        }
        var file = fileMapper.selectOne(Wrappers.<KnowledgeFileEntity>lambdaQuery()
                .eq(KnowledgeFileEntity::getOwnerAccountId, knowledgeBase.getOwnerAccountId())
                .eq(KnowledgeFileEntity::getId, fileId).last("FOR SHARE"));
        if (file == null) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeFileApiCode.FILE_NOT_FOUND, "文件不存在");
        }
        if (documentMapper.exists(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId, knowledgeBase.getId())
                .eq(KnowledgeDocumentEntity::getFileId, fileId))) {
            throw new KnowledgeApiException(HttpStatus.CONFLICT, KnowledgeDocumentApiCode.FILE_ALREADY_LINKED,
                    "该文件已加入此知识库");
        }

        var defaults = settings == null ? settingsResolver.forKnowledgeBase(knowledgeBase) : settings;
        var indexSettings = settingsResolver.resolve(null, null, null, chunkSize, chunkOverlap, defaults);
        var document = new KnowledgeDocumentEntity();
        document.setKnowledgeBaseId(knowledgeBase.getId());
        document.setFileId(fileId);
        document.setSourceVersion(file.getCurrentVersion());
        document.setFileName(file.getFileName());
        document.setFormat(file.getFormat());
        document.setSizeBytes(file.getSizeBytes());
        document.setStorageBucket(file.getStorageBucket());
        document.setEmbeddingProvider(indexSettings.embeddingProvider());
        document.setEmbeddingModel(indexSettings.embeddingModel());
        document.setEmbeddingDimensions(indexSettings.embeddingDimensions());
        document.setEmbeddingInputVersion(KnowledgeEmbeddingInput.CONTEXT_VERSION);
        document.setChunkSizeCharacters(indexSettings.chunkSizeCharacters());
        document.setChunkOverlapCharacters(indexSettings.chunkOverlapCharacters());
        documentMapper.insert(document);
        if (document.getId() == null) {
            throw new IllegalStateException("数据库未返回新文档标识");
        }
        touch(knowledgeBase);
        return KnowledgeDocumentServiceImpl.toResponse(documentMapper.selectById(document.getId()));
    }

    private KnowledgeBaseEntity lockKnowledgeBase(UUID ownerAccountId, UUID knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            throw new KnowledgeApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "知识库标识不能为空");
        }
        var knowledgeBase = knowledgeBaseMapper.selectOne(Wrappers.<KnowledgeBaseEntity>lambdaQuery()
                .eq(KnowledgeBaseEntity::getOwnerAccountId, ownerAccountId)
                .eq(KnowledgeBaseEntity::getId, knowledgeBaseId).last("FOR NO KEY UPDATE"));
        if (knowledgeBase == null) {
            throw new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,
                    "知识库不存在");
        }
        return knowledgeBase;
    }

    private void touch(KnowledgeBaseEntity knowledgeBase) {
        knowledgeBaseMapper.update(Wrappers.<KnowledgeBaseEntity>lambdaUpdate()
                .eq(KnowledgeBaseEntity::getOwnerAccountId, knowledgeBase.getOwnerAccountId())
                .eq(KnowledgeBaseEntity::getId, knowledgeBase.getId())
                .setSql("updated_at = clock_timestamp(), search_revision = gen_random_uuid()"));
    }
}
