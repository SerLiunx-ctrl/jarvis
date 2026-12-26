package com.serliunx.langchain.knowledge.index;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

import java.net.URI;
import java.time.Duration;

/**
 * 配置默认向量模型，以及各服务类型在服务端使用的连接地址和密钥。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@ConfigurationProperties("jarvis.knowledge.embedding")
record KnowledgeEmbeddingProperties(
        @DefaultValue("ollama") Provider provider,
        @DefaultValue("http://127.0.0.1:11434") URI baseUrl,
        @DefaultValue("nomic-embed-text") String model,
        @DefaultValue("768") int dimensions,
        String apiKey,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("30s") Duration readTimeout,
        @DefaultValue("http://127.0.0.1:11434") URI ollamaBaseUrl,
        String ollamaApiKey,
        URI openaiCompatibleBaseUrl,
        String openaiCompatibleApiKey) {

    @ConstructorBinding
    KnowledgeEmbeddingProperties {
        Assert.notNull(provider, "必须配置向量模型服务类型");
        requireBaseUrl(baseUrl);
        if (ollamaBaseUrl == null || ollamaBaseUrl.toString().isEmpty()) {
            ollamaBaseUrl = URI.create("http://127.0.0.1:11434");
        }
        requireBaseUrl(ollamaBaseUrl);
        if (openaiCompatibleBaseUrl != null && openaiCompatibleBaseUrl.toString().isEmpty()) {
            openaiCompatibleBaseUrl = null;
        }
        if (openaiCompatibleBaseUrl != null) {
            requireBaseUrl(openaiCompatibleBaseUrl);
        }
        Assert.hasText(model, "必须配置向量模型名称");
        Assert.isTrue(dimensions >= 1 && dimensions <= 16_000, "向量模型的预期输出维度须在 1 至 16000 之间");
        requireApiKey(apiKey);
        requireApiKey(ollamaApiKey);
        requireApiKey(openaiCompatibleApiKey);
        requireTimeout(connectTimeout, "向量模型连接超时须至少为 1 毫秒");
        requireTimeout(readTimeout, "向量模型读取超时须至少为 1 毫秒");
    }

    KnowledgeEmbeddingProperties(Provider provider, URI baseUrl, String model, int dimensions, String apiKey,
                                 Duration connectTimeout, Duration readTimeout) {
        this(provider, baseUrl, model, dimensions, apiKey, connectTimeout, readTimeout, null, null, null, null);
    }

    URI baseUrlFor(Provider target) {
        if (target == provider) {
            return baseUrl;
        }
        return switch (target) {
            case OLLAMA -> ollamaBaseUrl;
            case OPENAI_COMPATIBLE -> openaiCompatibleBaseUrl;
        };
    }

    String apiKeyFor(Provider target) {
        if (target == provider) {
            return apiKey;
        }
        return switch (target) {
            case OLLAMA -> ollamaApiKey;
            case OPENAI_COMPATIBLE -> openaiCompatibleApiKey;
        };
    }

    /**
     * 返回不包含服务地址和 API 密钥的向量配置摘要。
     *
     * @return 服务类型、模型名称和预期维度
     */
    @Override
    public String toString() {
        return "KnowledgeEmbeddingProperties[provider=" + provider + ", model=" + model + ", dimensions=" + dimensions + "]";
    }

    private static void requireBaseUrl(URI value) {
        Assert.isTrue(value != null && value.getHost() != null
                        && ("http".equalsIgnoreCase(value.getScheme()) || "https".equalsIgnoreCase(value.getScheme()))
                        && value.getRawUserInfo() == null && value.getRawQuery() == null && value.getRawFragment() == null,
                "向量模型服务地址须为不含凭据、查询参数或片段的 HTTP 或 HTTPS 地址");
    }

    private static void requireApiKey(String value) {
        Assert.isTrue(value == null || value.isBlank() || value.chars().allMatch(character -> character >= 33 && character <= 126),
                "向量模型 API 密钥包含不支持的字符");
    }

    private static void requireTimeout(Duration value, String message) {
        Assert.isTrue(value != null && value.compareTo(Duration.ofMillis(1)) >= 0, message);
    }

    enum Provider {
        OLLAMA,
        OPENAI_COMPATIBLE
    }
}
