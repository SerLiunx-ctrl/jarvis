package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingProperties.Provider;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.http.client.jdk.JdkHttpClient;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;

/**
 * 调用 Ollama 或 OpenAI 兼容接口批量生成向量，并校验结果与输入一一对应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Component
@EnableConfigurationProperties(KnowledgeEmbeddingProperties.class)
public final class KnowledgeEmbeddingClient {

    private final KnowledgeEmbeddingProperties properties;
    private final ObjectMapper mapper;
    private final JdkHttpClient client;

    KnowledgeEmbeddingClient(KnowledgeEmbeddingProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
        this.client = JdkHttpClient.builder()
                .httpClientBuilder(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER))
                .connectTimeout(properties.connectTimeout())
                .readTimeout(properties.readTimeout())
                .build();
    }

    @PreDestroy
    void close() throws IOException {
        client.close();
    }

    /**
     * 返回可用于标识索引配置的服务类型。
     *
     * @return {@code ollama} 或 {@code openai-compatible}
     */
    public String provider() {
        return switch (properties.provider()) {
            case OLLAMA -> "ollama";
            case OPENAI_COMPATIBLE -> "openai-compatible";
        };
    }

    /**
     * 返回请求模型服务时使用的模型名称。
     *
     * @return 配置的向量模型名称
     */
    public String model() {
        return properties.model();
    }

    /**
     * 返回索引要求的向量输出维度。
     *
     * @return 每个向量必须包含的分量数量
     */
    public int dimensions() {
        return properties.dimensions();
    }

    /**
     * 为一批非空文本生成向量，返回顺序与输入顺序一致。
     *
     * @param texts 待生成向量的文本，空列表无需请求模型服务
     * @return 按输入顺序排列的有限非零向量
     * @throws KnowledgeEmbeddingException 输入有误、服务请求失败或模型响应不符合约定时抛出
     */
    public List<float[]> embed(List<String> texts) {
        return embed(new EmbeddingProfile(provider(), model(), dimensions()), texts);
    }

    /**
     * 使用指定知识库的模型配置批量生成向量，连接地址和 API 密钥由服务端决定。
     *
     * @param profile 知识库使用的服务类型、模型名称和预期向量维度
     * @param texts 待生成向量的文本，空列表无需请求模型服务
     * @return 按输入顺序排列的有限非零向量
     * @throws KnowledgeEmbeddingException 参数无效、服务请求失败或返回的向量不符合配置时抛出
     */
    public List<float[]> embed(EmbeddingProfile profile, List<String> texts) {
        if (texts == null || texts.stream().anyMatch(text -> text == null || text.isBlank())) {
            throw new KnowledgeEmbeddingException("生成向量的输入文本不能为空", false);
        }
        if (texts.isEmpty()) {
            return List.of();
        }
        Provider provider = resolveProvider(profile);
        String baseUrl = sdkBaseUrl(provider, properties.baseUrlFor(provider));
        URI endpoint = URI.create(baseUrl + (provider == Provider.OLLAMA ? "/api/embed" : "/embeddings"));
        try {
            var input = texts.stream().map(TextSegment::from).toList();
            var transport = new KnowledgeEmbeddingTransport(client, mapper, provider, endpoint,
                    input.size(), profile.dimensions(), properties.connectTimeout(), properties.readTimeout());
            EmbeddingModel embeddingModel = buildModel(profile, provider, baseUrl, transport, input.size());
            List<Embedding> embeddings = embeddingModel.embedAll(input).content();
            if (embeddings.size() != input.size()) {
                throw new KnowledgeEmbeddingException("向量模型返回的向量数量与请求不符", false);
            }
            return embeddings.stream().map(Embedding::vector).toList();
        } catch (KnowledgeEmbeddingException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            if (exception.getCause() instanceof KnowledgeEmbeddingException failure) {
                throw failure;
            }
            throw new KnowledgeEmbeddingException("无法生成向量或解析模型响应", false);
        }
    }

    private EmbeddingModel buildModel(EmbeddingProfile profile, Provider provider, String baseUrl,
                                      KnowledgeEmbeddingTransport transport, int batchSize) {
        String apiKey = properties.apiKeyFor(provider);
        boolean hasKey = apiKey != null && !apiKey.isBlank();
        return switch (provider) {
            case OLLAMA -> OllamaEmbeddingModel.builder()
                    .baseUrl(baseUrl)
                    .modelName(profile.model())
                    .httpClientBuilder(transport)
                    .customHeaders(hasKey ? Map.of("Authorization", "Bearer " + apiKey) : Map.of())
                    .maxRetries(0)
                    .logRequests(false)
                    .logResponses(false)
                    .build();
            case OPENAI_COMPATIBLE -> OpenAiEmbeddingModel.builder()
                    .baseUrl(baseUrl)
                    .modelName(profile.model())
                    .apiKey(hasKey ? apiKey : null)
                    .httpClientBuilder(transport)
                    .maxSegmentsPerBatch(batchSize)
                    .encodingFormat("float")
                    .maxRetries(0)
                    .logRequests(false)
                    .logResponses(false)
                    .build();
        };
    }

    private static Provider resolveProvider(EmbeddingProfile profile) {
        if (profile == null || profile.model() == null || profile.model().isBlank()
                || profile.dimensions() < 1 || profile.dimensions() > 16_000) {
            throw new KnowledgeEmbeddingException("向量模型配置无效", false);
        }
        return switch (profile.provider()) {
            case "ollama" -> Provider.OLLAMA;
            case "openai-compatible" -> Provider.OPENAI_COMPATIBLE;
            case null, default -> throw new KnowledgeEmbeddingException("不支持所选的向量模型服务类型", false);
        };
    }

    private static String sdkBaseUrl(Provider provider, URI baseUrl) {
        if (baseUrl == null) {
            throw new KnowledgeEmbeddingException("未配置所选向量模型服务的连接地址", false);
        }
        String base = baseUrl.toASCIIString().replaceFirst("/+$", "");
        return switch (provider) {
            case OLLAMA -> base.endsWith("/api") ? base.substring(0, base.length() - "/api".length()) : base;
            case OPENAI_COMPATIBLE -> base.endsWith("/v1") ? base : base + "/v1";
        };
    }
}
