package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentChunkResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;

import com.serliunx.langchain.knowledge.dto.PublicChunkContext;
import org.springframework.core.io.InputStreamSource;

import java.util.List;
import java.util.UUID;

/**
 * 定义应用在授权范围内可使用的知识库、文档、切片及检索能力。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public interface KnowledgeOpenApiService {

    /**
     * 在应用所属账号下创建知识库，并授权给当前应用。
     *
     * @param principal 已认证应用
     * @param settings 知识库名称和索引设置
     * @return 新建知识库的详情
     */
    KnowledgeBaseResponse create(ApplicationPrincipal principal, KnowledgeBaseRequest settings);

    /**
     * 查询应用可访问的知识库详情。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 目标知识库
     * @return 知识库详情与有效配置
     */
    KnowledgeBaseResponse find(ApplicationPrincipal principal, UUID knowledgeBaseId);

    /**
     * 修改应用可访问的知识库名称或索引设置。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 目标知识库
     * @param settings 需要修改的名称及设置
     * @return 更新后的知识库详情
     */
    KnowledgeBaseResponse update(ApplicationPrincipal principal, UUID knowledgeBaseId, KnowledgeBaseRequest settings);

    /**
     * 删除应用可访问的知识库及其文档。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 目标知识库
     */
    void delete(ApplicationPrincipal principal, UUID knowledgeBaseId);

    /**
     * 在应用可访问的知识库中保存文档并提交索引。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 文档所属知识库
     * @param fileName 原始文件名
     * @param sizeBytes 文件字节数
     * @param content 支持按需再次读取的文件来源
     * @param idempotencyKey 可选幂等键
     * @param chunkSizeCharacters 文档级切片长度，为 {@code null} 时继承知识库设置
     * @param chunkOverlapCharacters 文档级切片重叠长度，为 {@code null} 时继承知识库设置
     * @return 已保存的文档信息及索引状态
     */
    KnowledgeDocumentResponse upload(ApplicationPrincipal principal, UUID knowledgeBaseId, String fileName, long sizeBytes,
                                     InputStreamSource content, Integer chunkSizeCharacters,
                                     Integer chunkOverlapCharacters, String idempotencyKey);

    /** 按顺序执行一批独立问题，执行前核验所有目标知识库的权限。 */
    List<KnowledgeSearchResponse> batch(ApplicationPrincipal principal, List<KnowledgeSearchRequest> requests);

    /** 查询可见的原文切片，前后窗口分别最多五片。 */
    PublicChunkContext context(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId,
                               UUID chunkId, int window);

    /**
     * 分页查询应用可访问知识库的文档。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 文档所属知识库
     * @param pagination 页码和每页条数
     * @return 文档资料及分页统计
     */
    PageResult<KnowledgeDocumentResponse> listDocuments(ApplicationPrincipal principal, UUID knowledgeBaseId,
                                                        PageQuery pagination);

    /**
     * 查询应用可访问知识库中的单个文档及其索引资料。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 文档所属知识库
     * @param documentId 目标文档
     * @return 文档详情
     */
    KnowledgeDocumentResponse findDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId);

    /**
     * 重新排队应用可访问的单个文档索引任务。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 文档所属知识库
     * @param documentId 待重新索引的文档标识
     * @return 排队后的索引状态和最近一次发布的信息
     */
    KnowledgeDocumentResponse reindexDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId);

    /**
     * 移除应用可访问知识库中的指定文档引用和切片。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 文档所属知识库
     * @param documentId 目标文档
     */
    void deleteDocument(ApplicationPrincipal principal, UUID knowledgeBaseId, UUID documentId);

    /**
     * 分页查询应用可访问的文档切片。
     *
     * @param principal 已认证应用
     * @param knowledgeBaseId 文档所属知识库
     * @param documentId 目标文档
     * @param pagination 页码和每页条数
     * @return 切片正文、标题路径及分页统计
     */
    PageResult<KnowledgeDocumentChunkResponse> listChunks(ApplicationPrincipal principal, UUID knowledgeBaseId,
                                                          UUID documentId, PageQuery pagination);

    /**
     * 在应用可访问的知识库内执行混合检索。
     *
     * @param principal 已认证应用
     * @param request 目标知识库、问题和可选的返回条数
     * @return 排序后的相关切片及来源
     */
    KnowledgeSearchResponse search(ApplicationPrincipal principal, KnowledgeSearchRequest request);
}
