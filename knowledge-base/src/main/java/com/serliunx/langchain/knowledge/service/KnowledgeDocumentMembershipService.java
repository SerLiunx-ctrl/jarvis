package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexSettings;

import java.io.InputStream;
import java.util.UUID;

/**
 * 定义把账号文件加入知识库和移除文档引用的操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public interface KnowledgeDocumentMembershipService {

    /**
     * 为同一账号下的知识库添加已有文件，并创建独立索引任务。
     *
     * @param ownerAccountId 文件和知识库所属账号
     * @param knowledgeBaseId 目标知识库
     * @param fileId 已存在的账号文件
     * @param settings 已知的知识库设置，为 {@code null} 时读取当前设置
     * @param chunkSizeCharacters 可选的文档级切片长度
     * @param chunkOverlapCharacters 可选的文档级切片重叠长度
     * @return 新建的知识库文档资料
     */
    KnowledgeDocumentResponse link(UUID ownerAccountId, UUID knowledgeBaseId, UUID fileId,
                                   KnowledgeIndexSettings settings, Integer chunkSizeCharacters,
                                   Integer chunkOverlapCharacters);

    /**
     * 在同一事务内创建账号文件并加入目标知识库。
     *
     * @param ownerAccountId 当前认证账号
     * @param knowledgeBaseId 目标知识库
     * @param fileName 上传文件名
     * @param sizeBytes 文件大小，单位为字节
     * @param content 由调用方关闭的文件内容流
     * @param chunkSizeCharacters 可选的文档级切片长度
     * @param chunkOverlapCharacters 可选的文档级切片重叠长度
     * @return 新建的知识库文档资料
     */
    KnowledgeDocumentResponse upload(UUID ownerAccountId, UUID knowledgeBaseId, String fileName, long sizeBytes,
                                     InputStream content, Integer chunkSizeCharacters, Integer chunkOverlapCharacters);

    /**
     * 移除指定知识库中的文档及其索引，保留账号文件。
     *
     * @param ownerAccountId 当前认证账号
     * @param knowledgeBaseId 目标知识库
     * @param documentId 文档标识
     */
    void unlink(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId);
}
