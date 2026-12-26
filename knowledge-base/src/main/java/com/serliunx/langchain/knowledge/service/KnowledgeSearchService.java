package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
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

    int DEFAULT_TOP_K = 5;
    int MAX_TOP_K = 20;
    int MAX_QUESTION_LENGTH = 1200;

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
