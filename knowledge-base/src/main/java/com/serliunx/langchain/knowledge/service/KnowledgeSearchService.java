package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchSettings;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;

import java.util.List;
import java.util.UUID;

/**
 * 定义按账号授权范围在指定知识库内检索相关切片的业务接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public interface KnowledgeSearchService {

    /** 在读取缓存前合并逐库文档可见范围与应用默认策略。空范围的库不参与检索。 */
    KnowledgeSearchResponse searchApplication(UUID owner, KnowledgeSearchRequest request,
            com.serliunx.langchain.knowledge.dto.KnowledgeSearchStrategy strategy,
            java.util.Map<UUID,List<UUID>> scopes);

    int DEFAULT_TOP_K = 5;
    int MAX_TOP_K = 20;
    int MAX_QUESTION_LENGTH = 1200;

    /**
     * 按请求、单库和全局配置的优先级检索。
     *
     * @param ownerAccountId 所属账号
     * @param request 问题、范围、策略及筛选
     * @param source 调用来源
     * @return 命中切片、上下文和诊断信息
     */
    KnowledgeSearchResponse search(UUID ownerAccountId, KnowledgeSearchRequest request, Source source);

    /**
     * 在协作服务已核准的单库文档集合中检索。调用方负责授予权限和返回前复核。
     *
     * @param owner 资源所有者
     * @param actor 消耗检索次数和并发名额的协作者
     * @param library 经授权的知识库
     * @param documents 服务端读取的可见文档，空集合禁止召回
     * @param question 检索问题
     * @param topK 返回上限
     * @return 只返回可访问文档中的命中项
     */
    List<KnowledgeSearchMatch> searchAccessible(UUID owner, UUID actor, UUID library, List<UUID> documents,
                                                 String question, int topK);

    /**
     * 执行评测查询，跳过缓存和线上检索统计。
     *
     * @param owner 所属账号
     * @param request 评测问题、知识库和实际策略
     * @return 实测检索响应
     */
    KnowledgeSearchResponse evaluate(UUID owner, KnowledgeSearchRequest request);

    /**
     * 获取知识库生效的策略及筛选。
     *
     * @param owner 所属账号
     * @param id 知识库标识
     * @return 检索设置
     */
    KnowledgeSearchSettings settings(UUID owner, UUID id);

    /**
     * 保存知识库检索设置，未填字段恢复为继承。
     *
     * @param owner 所属账号
     * @param settings 知识库及策略
     * @return 保存后生效的设置
     */
    KnowledgeSearchSettings saveSettings(UUID owner, KnowledgeSearchSettings settings);

    /**
     * 将问题向量化，并从指定知识库的兼容索引中融合标题、正文关键词和向量候选。
     *
     * @param ownerAccountId 当前账号标识
     * @param knowledgeBaseIds 待检索的知识库标识列表
     * @param question 待检索的问题
     * @param topK 需要返回的最多切片数，为 {@code null} 时使用默认值
     * @param source 平台或开放接口请求来源
     * @return 融合排序后的切片和来源信息
     * @throws ApiException 参数无效、知识库不可访问、索引模型不匹配或向量服务不可用时抛出
     */
    KnowledgeSearchResponse search(UUID ownerAccountId, List<UUID> knowledgeBaseIds, String question, Integer topK, Source source);
}
