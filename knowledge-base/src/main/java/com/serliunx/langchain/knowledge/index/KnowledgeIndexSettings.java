package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;

/**
 * 表示完成默认值合并后实际用于文档处理和检索的索引配置。
 *
 * @param embeddingProvider 向量模型供应商
 * @param embeddingModel 向量模型名称
 * @param embeddingDimensions 向量维度
 * @param chunkSizeCharacters 切片的最大 Unicode 码点数
 * @param chunkOverlapCharacters 相邻切片最多重叠的 Unicode 码点数
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public record KnowledgeIndexSettings(
        String embeddingProvider,
        String embeddingModel,
        int embeddingDimensions,
        int chunkSizeCharacters,
        int chunkOverlapCharacters) {

    /**
     * 提取生成向量和筛选兼容索引所用的模型信息。
     *
     * @return 包含供应商、模型和维度的向量配置
     */
    public EmbeddingProfile embeddingProfile() {
        return new EmbeddingProfile(embeddingProvider, embeddingModel, embeddingDimensions);
    }
}
