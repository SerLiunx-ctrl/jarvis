package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeDocumentResponse;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;

import java.io.InputStream;
import java.util.UUID;

/**
 * 定义账号所属知识库内的文档管理和索引重建操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public interface KnowledgeDocumentService {

    /**
     * 以所属知识库的索引设置上传受支持的文档，保存原文件和元数据。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param originalFilename 上传时提供的原始文件名
     * @param sizeBytes 文件的字节数
     * @param content 由调用方关闭的文档内容流
     * @return 处于待处理状态的新建文档元数据
     * @throws KnowledgeApiException 知识库不可访问、文档无效或格式不受支持时抛出
     */
    KnowledgeDocumentResponse upload(UUID ownerAccountId, UUID knowledgeBaseId, String originalFilename,
                                     long sizeBytes, InputStream content);

    /**
     * 上传文档，并保存用于异步索引的有效模型及切片设置。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param originalFilename 上传时提供的原始文件名
     * @param sizeBytes 文件的字节数
     * @param content 由调用方关闭的文档内容流
     * @param chunkSizeCharacters 文档级切片大小，为 {@code null} 时继承知识库设置
     * @param chunkOverlapCharacters 文档级重叠字符数，为 {@code null} 时继承知识库设置
     * @return 处于待处理状态的新建文档及其索引设置
     * @throws KnowledgeApiException 知识库不可访问、文档无效或格式不受支持时抛出
     * @throws ApiException 文档级切片设置无效时抛出
     */
    KnowledgeDocumentResponse upload(UUID ownerAccountId, UUID knowledgeBaseId, String originalFilename,
                                     long sizeBytes, InputStream content, Integer chunkSizeCharacters,
                                     Integer chunkOverlapCharacters);

    /**
     * 将同账号的已有文件加入知识库并创建待索引文档。
     *
     * @param ownerAccountId 文件和知识库所属账号
     * @param knowledgeBaseId 目标知识库
     * @param fileId 待加入的账号文件
     * @param chunkSizeCharacters 可选的文档级切片长度
     * @param chunkOverlapCharacters 可选的文档级切片重叠长度
     * @return 新建的知识库文档
     */
    KnowledgeDocumentResponse link(UUID ownerAccountId, UUID knowledgeBaseId, UUID fileId,
                                   Integer chunkSizeCharacters, Integer chunkOverlapCharacters);

    /**
     * 按条件筛选指定知识库的文档，并按创建时间和标识降序分页。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param pagination 页码和每页条数
     * @param name 可选的文档名称搜索词
     * @param format 可选的文档格式
     * @param status 可选的索引状态
     * @return 当前页的文档元数据及总条数
     * @throws KnowledgeApiException 当前账号名下没有该知识库时抛出
     * @throws ApiException 筛选参数无效时抛出
     */
    PageResult<KnowledgeDocumentResponse> list(UUID ownerAccountId, UUID knowledgeBaseId, PageQuery pagination,
                                               String name, String format, String status);

    /**
     * 根据同一组归属与筛选条件，在数据库中排序后分页。同值记录按标识降序排列。
     *
     * @param sortBy 排序字段，仅支持 fileName、format、sizeBytes、chunkCount、status、createdAt
     * @param sortOrder 排序方向，asc 升序、desc 降序
     * @return 当前页记录和总数
     */
    PageResult<KnowledgeDocumentResponse> list(UUID ownerAccountId, UUID knowledgeBaseId, PageQuery pagination,
                                               String name, String format, String status,
                                            String sortBy, String sortOrder);

    /**
     * 查询指定知识库内的一个文档的元数据。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 文档标识
     * @return 文档元数据
     * @throws KnowledgeApiException 当前账号名下没有该知识库或该知识库内没有指定文档时抛出
     */
    KnowledgeDocumentResponse find(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId);

    /**
     * 为已就绪或索引失败的文档创建新一轮索引任务，沿用该文档的索引设置。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 待重新索引的文档标识
     * @return 已重新排队的文档元数据及上次发布的索引信息
     * @throws KnowledgeApiException 文档不可访问或已有索引任务时抛出
     */
    KnowledgeDocumentResponse reindex(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId);

    /**
     * 删除知识库中的文档引用和切片，保留账号文件。
     *
     * @param ownerAccountId 所属账号标识
     * @param knowledgeBaseId 知识库标识
     * @param documentId 文档标识
     * @throws KnowledgeApiException 当前账号名下没有该知识库或该知识库内没有指定文档时抛出
     */
    void delete(UUID ownerAccountId, UUID knowledgeBaseId, UUID documentId);
}
