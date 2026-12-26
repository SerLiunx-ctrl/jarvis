package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeFileResponse;

import com.serliunx.langchain.knowledge.dto.FileRevision;
import java.io.InputStream;
import java.util.UUID;

/**
 * 定义登录账号的文件管理和内容读取操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public interface KnowledgeFileService {

    /**
     * 保存账号文件，供之后加入知识库使用。
     *
     * @param ownerAccountId 文件所属账号
     * @param originalFilename 上传时提供的文件名
     * @param sizeBytes 声明的文件字节数
     * @param content 由调用方关闭的内容流
     * @return 新建文件资料
     */
    KnowledgeFileResponse upload(UUID ownerAccountId, String originalFilename, long sizeBytes, InputStream content);

    /**
     * 按文件名、格式和引用情况筛选并分页查询账号文件。
     *
     * @param ownerAccountId 文件所属账号
     * @param name 可选的文件名搜索词
     * @param format 可选的文件格式
     * @param referenced 可选的引用状态
     * @param pagination 页码和每页条数
     * @return 文件及其引用的分页资料
     */
    PageResult<KnowledgeFileResponse> list(UUID ownerAccountId, String name, String format, Boolean referenced,
                                          String folder, String tag, String sha256, PageQuery pagination);

    /**
     * 根据同一组归属与筛选条件，在数据库中排序后分页。同值记录按标识降序排列。
     *
     * @param sortBy 排序字段，仅支持 fileName、format、sizeBytes、createdAt
     * @param sortOrder 排序方向，asc 升序、desc 降序
     * @return 当前页记录和总数
     */
    PageResult<KnowledgeFileResponse> list(UUID ownerAccountId, String name, String format, Boolean referenced,
                                          String folder, String tag, String sha256, PageQuery pagination,
                                            String sortBy, String sortOrder);

    /** 使用同格式原件生成新版本并为关联知识库重新排队。 */
    KnowledgeFileResponse replace(UUID ownerAccountId, UUID fileId, String originalFilename, long sizeBytes, InputStream content);

    /** 修改文件夹及标签并使相关检索缓存失效。 */
    KnowledgeFileResponse organize(UUID ownerAccountId, FileRevision.Organize request);

    /** 分页查看账号文件的历史版本。 */
    PageResult<FileRevision> versions(UUID ownerAccountId, UUID fileId, PageQuery pagination);

    /** 以指定历史版本为新当前版本，保留此前各版。 */
    KnowledgeFileResponse restore(UUID ownerAccountId, FileRevision.Restore request);

    /**
     * 查询当前账号的文件详情及引用状态。
     *
     * @param ownerAccountId 文件所属账号
     * @param fileId 文件标识
     * @return 该文件的资料和引用
     */
    KnowledgeFileResponse find(UUID ownerAccountId, UUID fileId);

    /**
     * 更改账号文件的名称并同步知识库中的显示文件名。
     *
     * @param ownerAccountId 文件所属账号
     * @param fileId 文件标识
     * @param fileName 新的完整文件名
     * @return 重命名后的文件资料及引用
     */
    KnowledgeFileResponse rename(UUID ownerAccountId, UUID fileId, String fileName);

    /**
     * 打开当前账号的文件供下载。
     *
     * @param ownerAccountId 文件所属账号
     * @param fileId 文件标识
     * @return 文件元数据及由调用方关闭的内容流
     */
    Download openDownload(UUID ownerAccountId, UUID fileId);

    /** 按账号、原件和版本读取，版本为空时读取最新版。 */
    Download openDownload(UUID ownerAccountId, UUID fileId, Integer version);

    /**
     * 删除无引用的账号文件，并在事务提交后清理文件内容。
     *
     * @param ownerAccountId 文件所属账号
     * @param fileId 文件标识
     */
    void delete(UUID ownerAccountId, UUID fileId);

    /** 在同一事务中删除本账号所选原文件和历史版本，任何文件不可删时整批回滚。 */
    void deleteBatch(UUID ownerAccountId, java.util.List<UUID> fileIds);

    /**
     * 携带发往下载响应的元数据和内容流。
     */
    record Download(String fileName, long sizeBytes, InputStream content) {
    }
}
