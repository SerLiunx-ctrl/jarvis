package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeEmbeddingProperties.Provider;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * 适配 LangChain4j 的同步向量请求，校验响应并沿用服务端配置的传输限制。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
final class KnowledgeEmbeddingTransport implements HttpClientBuilder, HttpClient {

    private final HttpClient delegate;
    private final ObjectMapper mapper;
    private final ObjectReader reader;
    private final Provider provider;
    private final URI endpoint;
    private final int expectedCount;
    private final int expectedDimensions;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    KnowledgeEmbeddingTransport(HttpClient delegate, ObjectMapper mapper, Provider provider, URI endpoint,
                                int expectedCount, int expectedDimensions, Duration connectTimeout,
                                Duration readTimeout) {
        this.delegate = delegate;
        this.mapper = mapper;
        this.reader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
        this.provider = provider;
        this.endpoint = endpoint;
        this.expectedCount = expectedCount;
        this.expectedDimensions = expectedDimensions;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    /**
     * 返回共享传输客户端已配置的连接超时。
     *
     * @return 连接超时
     */
    @Override
    public Duration connectTimeout() {
        return connectTimeout;
    }

    /**
     * 保留共享客户端的连接超时，以服务端配置为准。
     *
     * @param timeout 模型 SDK 给出的连接超时
     * @return 当前传输适配器
     */
    @Override
    public HttpClientBuilder connectTimeout(Duration timeout) {
        return this;
    }

    /**
     * 返回共享传输客户端已配置的读取超时。
     *
     * @return 读取超时
     */
    @Override
    public Duration readTimeout() {
        return readTimeout;
    }

    /**
     * 保留共享客户端的读取超时，以服务端配置为准。
     *
     * @param timeout 模型 SDK 给出的读取超时
     * @return 当前传输适配器
     */
    @Override
    public HttpClientBuilder readTimeout(Duration timeout) {
        return this;
    }

    /**
     * 返回当前批次专用的同步传输适配器。
     *
     * @return 使用共享连接执行请求的客户端
     */
    @Override
    public HttpClient build() {
        return this;
    }

    /**
     * 向已配置的模型端点发送 SDK 请求，并将通过校验的响应交还 SDK。
     *
     * @param request 模型 SDK 构造的 HTTP 请求
     * @return 供模型 SDK 解析的响应
     * @throws KnowledgeEmbeddingException 请求失败或响应无效时抛出脱敏异常
     */
    @Override
    public SuccessfulHttpResponse execute(HttpRequest request) {
        if (!endpoint.equals(URI.create(request.url()))) {
            throw failure("向量模型请求地址与服务端配置不符");
        }
        var response = send(provider == Provider.OLLAMA ? withoutTruncation(request) : request);
        return verifyResponse(response);
    }

    /**
     * 拒绝 SSE 调用，向量接口使用同步批量 JSON 响应。
     *
     * @param request HTTP 请求
     * @param parser SSE 解析器
     * @param listener SSE 监听器
     * @throws UnsupportedOperationException 始终抛出
     */
    @Override
    public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
        throw new UnsupportedOperationException("向量模型传输不支持 SSE");
    }

    private HttpRequest withoutTruncation(HttpRequest request) {
        try {
            if (reader.readTree(request.body()) instanceof ObjectNode body) {
                // Ollama 适配器未暴露此选项，防止服务端静默截断索引内容。
                body.put("truncate", false);
                return HttpRequest.builder()
                        .url(request.url())
                        .method(request.method())
                        .headers(request.headers())
                        .body(mapper.writeValueAsString(body))
                        .build();
            }
        } catch (JacksonException exception) {
            throw failure("无法构造向量模型请求");
        }
        throw failure("无法构造向量模型请求");
    }

    private SuccessfulHttpResponse send(HttpRequest request) {
        var pending = delegate.executeAsync(request);
        try {
            // JDK 请求超时只等到响应头，此处一并限制 JSON 响应体的读取时间。
            return pending.get(readTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException exception) {
            pending.cancel(true);
            throw connectionFailure();
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw connectionFailure();
        } catch (ExecutionException exception) {
            throw translateTransportFailure(exception.getCause());
        }
    }

    private static KnowledgeEmbeddingException translateTransportFailure(Throwable cause) {
        if (cause instanceof HttpException response) {
            int status = response.statusCode();
            boolean retryable = status == 429 || status >= 500 && status <= 599;
            return new KnowledgeEmbeddingException("向量模型服务返回 HTTP " + status, retryable);
        }
        if (cause instanceof TimeoutException || cause instanceof IOException || cause.getCause() instanceof IOException) {
            return connectionFailure();
        }
        return failure("无法发送向量模型请求");
    }

    private static KnowledgeEmbeddingException connectionFailure() {
        return new KnowledgeEmbeddingException("连接或读取向量模型服务失败", true);
    }

    private SuccessfulHttpResponse verifyResponse(SuccessfulHttpResponse response) {
        try {
            if (!(reader.readTree(response.body()) instanceof ObjectNode body)) {
                throw failure("向量模型服务返回无效 JSON 对象");
            }
            var rows = body.path(provider == Provider.OLLAMA ? "embeddings" : "data");
            if (!(rows instanceof ArrayNode vectors) || vectors.size() != expectedCount) {
                throw failure("向量模型返回的向量数量与请求不符");
            }
            if (provider == Provider.OLLAMA) {
                vectors.forEach(this::verifyVector);
                return response;
            }
            return orderedResponse(response, body, vectors);
        } catch (JacksonException exception) {
            throw failure("向量模型服务返回无效 JSON");
        }
    }

    private SuccessfulHttpResponse orderedResponse(SuccessfulHttpResponse response, ObjectNode body, ArrayNode rows) {
        JsonNode[] ordered = new JsonNode[expectedCount];
        boolean reorder = false;
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            JsonNode row = rows.get(rowIndex);
            JsonNode index = row.path("index");
            int position = index.isIntegralNumber() && index.canConvertToInt() ? index.intValue() : -1;
            if (position < 0 || position >= ordered.length || ordered[position] != null) {
                throw failure("向量模型响应的向量位置缺失、重复或超出请求范围");
            }
            verifyVector(row.path("embedding"));
            ordered[position] = row;
            reorder |= position != rowIndex;
        }
        if (!reorder) {
            return response;
        }

        // OpenAI 适配器按数组顺序读取，并不使用响应里的 index 字段。
        ArrayNode sorted = body.putArray("data");
        for (JsonNode row : ordered) {
            sorted.add(row);
        }
        return SuccessfulHttpResponse.builder()
                .statusCode(response.statusCode())
                .headers(response.headers())
                .body(mapper.writeValueAsString(body))
                .build();
    }

    private void verifyVector(JsonNode vector) {
        if (!vector.isArray() || vector.size() != expectedDimensions) {
            throw failure("向量模型返回的向量维度与配置不符");
        }
        boolean nonzero = false;
        for (JsonNode component : vector) {
            float value = component.isNumber() ? component.floatValue() : Float.NaN;
            if (!Float.isFinite(value)) {
                throw failure("向量模型返回了非数值或非有限的向量分量");
            }
            nonzero |= value != 0.0f;
        }
        if (!nonzero) {
            throw failure("向量模型返回了全零向量");
        }
    }

    private static KnowledgeEmbeddingException failure(String message) {
        return new KnowledgeEmbeddingException(message, false);
    }
}
