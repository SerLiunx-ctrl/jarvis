package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.entity.KnowledgeBaseEntity;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 合并全局默认配置及知识库、文档的显式取值，并校验合并后的索引参数。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Component
@EnableConfigurationProperties(KnowledgeDocumentIndexProperties.class)
public class KnowledgeIndexSettingsResolver {

    private final KnowledgeIndexSettings defaults;

    KnowledgeIndexSettingsResolver(KnowledgeEmbeddingClient embeddingClient, KnowledgeDocumentIndexProperties properties) {
        this.defaults = new KnowledgeIndexSettings(embeddingClient.provider(), embeddingClient.model(),
                embeddingClient.dimensions(), properties.chunkSizeCharacters(), properties.chunkOverlapCharacters());
    }

    /**
     * 获取应用配置提供的索引默认值。
     *
     * @return 全局模型及切片默认配置
     */
    public KnowledgeIndexSettings defaults() {
        return defaults;
    }

    /**
     * 解析知识库的持久化配置，历史知识库的缺项使用全局默认值。
     *
     * @param knowledgeBase 已查询到的知识库数据
     * @return 知识库当前有效的索引配置
     */
    public KnowledgeIndexSettings forKnowledgeBase(KnowledgeBaseEntity knowledgeBase) {
        return resolve(knowledgeBase.getEmbeddingProvider(), knowledgeBase.getEmbeddingModel(),
                knowledgeBase.getEmbeddingDimensions(), knowledgeBase.getChunkSizeCharacters(),
                knowledgeBase.getChunkOverlapCharacters(), defaults);
    }

    /**
     * 用当前层提供的字段覆盖后一层默认配置，校验模型与切片参数的组合。
     *
     * @param provider 当前层的向量供应商
     * @param model 当前层的向量模型
     * @param dimensions 当前层的向量维度
     * @param chunkSize 当前层的切片长度上限
     * @param chunkOverlap 当前层的切片重叠长度
     * @param fallback 当前层缺项时使用的配置
     * @return 解析后的完整索引配置
     * @throws ApiException 供应商、模型、维度或切片参数无效时抛出
     */
    public KnowledgeIndexSettings resolve(String provider, String model, Integer dimensions, Integer chunkSize,
                                         Integer chunkOverlap, KnowledgeIndexSettings fallback) {
        String selectedProvider = provider == null ? fallback.embeddingProvider() : provider.strip().toLowerCase(Locale.ROOT);
        String selectedModel = model == null ? fallback.embeddingModel() : model.strip();
        int selectedDimensions = dimensions == null ? fallback.embeddingDimensions() : dimensions;
        int selectedChunkSize = chunkSize == null ? fallback.chunkSizeCharacters() : chunkSize;
        int selectedChunkOverlap = chunkOverlap == null ? fallback.chunkOverlapCharacters() : chunkOverlap;

        if (!"ollama".equals(selectedProvider) && !"openai-compatible".equals(selectedProvider)) {
            throw invalid("向量模型供应商须为 ollama 或 openai-compatible");
        }
        if (selectedModel.isBlank() || selectedModel.indexOf('\0') >= 0) {
            throw invalid("向量模型名称不能为空或包含空字符");
        }
        if (selectedDimensions < 1 || selectedDimensions > 16_000) {
            throw invalid("向量维度须在 1 至 16000 之间");
        }
        if (selectedChunkSize < 1) {
            throw invalid("切片长度须大于零");
        }
        if (selectedChunkOverlap < 0 || selectedChunkOverlap >= selectedChunkSize) {
            throw invalid("切片重叠长度须大于或等于零，且小于切片长度");
        }
        return new KnowledgeIndexSettings(selectedProvider, selectedModel, selectedDimensions,
                selectedChunkSize, selectedChunkOverlap);
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }
}
