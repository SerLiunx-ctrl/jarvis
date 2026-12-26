package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseFilterOptionsResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseSummaryResponse;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;

import java.util.List;
import java.util.UUID;

/**
 * 定义当前账号范围内的知识库管理操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public interface KnowledgeBaseService {

    /**
     * 为指定账号创建知识库，并用系统默认值补齐未指定的索引设置。
     *
     * @param ownerAccountId 所属账号标识
     * @param request 包含名称和可选索引设置的创建请求
     * @param fileIds 需要同时引用的账号文件标识列表
     * @return 新建知识库的信息
     * @throws ApiException 所属账号不存在或名称、索引设置无效时抛出
     */
    KnowledgeBaseResponse create(UUID ownerAccountId, KnowledgeBaseRequest request, List<UUID> fileIds);

    /** 新库可同时应用解析规则，让首批文档按同一策略执行。 */
    KnowledgeBaseResponse create(UUID ownerAccountId, KnowledgeBaseRequest request, List<UUID> fileIds,
            com.serliunx.langchain.knowledge.dto.Processing.Rules processing);

    /**
     * 按条件筛选并分页列出指定账号的知识库，补齐文档引用和应用授权信息。
     *
     * @param ownerAccountId 所属账号标识
     * @param pagination 页码和每页条数
     * @param name 可选的名称搜索词
     * @param embeddingModel 可选的当前向量模型名称
     * @param appId 可选的绑定应用标识
     * @param bound 可选的应用绑定状态
     * @return 当前页的知识库记录及总条数
     * @throws ApiException 筛选参数无效时抛出
     */
    PageResult<KnowledgeBaseSummaryResponse> list(UUID ownerAccountId, PageQuery pagination, String name,
                                                  String embeddingModel, UUID appId, Boolean bound);

    /**
     * 查询指定账号的知识库模型与应用筛选选项。
     *
     * @param ownerAccountId 所属账号标识
     * @return 当前账号的筛选选项
     */
    KnowledgeBaseFilterOptionsResponse filterOptions(UUID ownerAccountId);

    /**
     * 一次核验全部知识库归属并获取各库的检索配置。
     *
     * @param ownerAccountId 所属账号标识
     * @param ids 知识库标识列表
     * @return 按标识排序的知识库资料
     * @throws ApiException 标识列表为空或任一知识库不属于当前账号时抛出
     */
    List<KnowledgeBaseResponse> findAll(UUID ownerAccountId, List<UUID> ids);

    /**
     * 查询指定账号名下的单个知识库。
     *
     * @param ownerAccountId 所属账号标识
     * @param id 知识库标识
     * @return 知识库的信息和当前有效的索引设置
     * @throws KnowledgeApiException 当前账号名下没有该知识库时抛出
     */
    KnowledgeBaseResponse find(UUID ownerAccountId, UUID id);

    /**
     * 更新指定账号名下的知识库，保留请求未指定的名称和索引设置。
     *
     * @param ownerAccountId 所属账号标识
     * @param id 知识库标识
     * @param request 包含待修改的名称或索引设置的请求
     * @param enabled 对应用开放的开关，为 {@code null} 时保留当前值
     * @return 更新后的知识库信息
     * @throws ApiException 当前账号名下没有该知识库或名称、索引设置无效时抛出
     */
    KnowledgeBaseResponse update(UUID ownerAccountId, UUID id, KnowledgeBaseRequest request, Boolean enabled);

    /**
     * 删除指定账号名下的知识库、文档引用及对应索引，保留账号文件。
     *
     * @param ownerAccountId 所属账号标识
     * @param id 知识库标识
     * @throws KnowledgeApiException 当前账号名下没有该知识库时抛出
     */
    void delete(UUID ownerAccountId, UUID id);
}
