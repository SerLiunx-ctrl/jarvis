package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 使用本地 HTTP 服务验证向量模型的请求格式、响应顺序和错误处理。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Timeout(10)
class KnowledgeEmbeddingClientTest {

    private static final String API_KEY = "test-only-embedding-key";
    private static final String ENDPOINT = "/gateway/v1/embeddings";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicReference<RecordedRequest> received = new AtomicReference<>();
    private HttpServer server;
    private KnowledgeEmbeddingClient embeddingClient;

    @BeforeEach
    void bindServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    @AfterEach
    void stopServer() throws IOException {
        if (embeddingClient != null) {
            embeddingClient.close();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void preservesTheEndpointPrefixAndRestoresTheInputOrder() {
        respondWith(200, """
                {"data":[{"index":1,"embedding":[0.75,0.125]},{"index":0,"embedding":[0.25,-0.5]}]}
                """);

        var vectors = client("/gateway/v1/").embed(List.of("第一段", "第二段"));

        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)).containsExactly(0.25f, -0.5f);
        assertThat(vectors.get(1)).containsExactly(0.75f, 0.125f);
        var request = received.get();
        assertThat(request).isNotNull();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo(ENDPOINT);
        assertThat(request.authorization()).isEqualTo("Bearer " + API_KEY);
        assertThat(request.body()).isEqualTo(mapper.readTree("""
                {"model":"test-embedding-model","input":["第一段","第二段"],"encoding_format":"float"}
                """));
    }

    @Test
    void marksRateLimitingRetryableWithoutExposingRequestOrResponseData() {
        String text = "private-document-marker";
        respondWith(429, "{\"error\":\"remote-debug-marker " + API_KEY + " " + text + "\"}");

        var failure = assertThrows(KnowledgeEmbeddingException.class, () -> client("/gateway").embed(List.of(text)));

        assertThat(failure.isRetryable()).isTrue();
        assertThat(failure).hasMessage("向量模型服务返回 HTTP 429").hasNoCause();
    }

    @Test
    void preservesOllamaProfileAndDisablesSilentTruncation() {
        String endpoint = "/gateway/api/embed";
        respondWith(endpoint, 200, """
                {"model":"alternate-ollama-model","embeddings":[[0.25,-0.5],[0.75,0.125]]}
                """);
        var properties = new KnowledgeEmbeddingProperties(KnowledgeEmbeddingProperties.Provider.OPENAI_COMPATIBLE,
                baseUrl("/openai/v1"), "test-embedding-model", 2, API_KEY, Duration.ofSeconds(2),
                Duration.ofSeconds(5), baseUrl("/gateway/api/"), "test-ollama-key", null, null);
        embeddingClient = new KnowledgeEmbeddingClient(properties, mapper);

        var vectors = embeddingClient.embed(new EmbeddingProfile("ollama", "alternate-ollama-model", 2),
                List.of("第一段", "  第二段  "));

        assertThat(vectors).hasSize(2);
        assertThat(vectors.getFirst()).containsExactly(0.25f, -0.5f);
        assertThat(vectors.getLast()).containsExactly(0.75f, 0.125f);
        var request = received.get();
        assertThat(request).isNotNull();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo(endpoint);
        assertThat(request.authorization()).isEqualTo("Bearer test-ollama-key");
        assertThat(request.body()).isEqualTo(mapper.readTree("""
                {"model":"alternate-ollama-model","input":["第一段","  第二段  "],"truncate":false}
                """));
    }

    @Test
    void rejectsDuplicateOpenAiIndexes() {
        respondWith(200, """
                {"data":[{"index":0,"embedding":[0.75,0.125]},{"index":0,"embedding":[0.25,-0.5]}]}
                """);

        var failure = assertThrows(KnowledgeEmbeddingException.class,
                () -> client("/gateway").embed(List.of("第一段", "第二段")));

        assertThat(failure.isRetryable()).isFalse();
        assertThat(failure).hasMessage("向量模型响应的向量位置缺失、重复或超出请求范围").hasNoCause();
    }

    @Test
    void timesOutWhenTheServerDoesNotCompleteTheResponseBody() {
        var headersSent = new CountDownLatch(1);
        var releaseResponse = new CountDownLatch(1);
        server.createContext(ENDPOINT, exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                headersSent.countDown();
                releaseResponse.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var properties = new KnowledgeEmbeddingProperties(KnowledgeEmbeddingProperties.Provider.OPENAI_COMPATIBLE,
                baseUrl("/gateway"), "test-embedding-model", 2, API_KEY, Duration.ofSeconds(2), Duration.ofSeconds(1));
        embeddingClient = new KnowledgeEmbeddingClient(properties, mapper);

        try {
            var failure = assertThrows(KnowledgeEmbeddingException.class,
                    () -> embeddingClient.embed(List.of("等待响应体")));

            assertThat(headersSent.getCount()).isZero();
            assertThat(failure.isRetryable()).isTrue();
            assertThat(failure).hasMessage("连接或读取向量模型服务失败").hasNoCause();
        } finally {
            releaseResponse.countDown();
        }
    }

    private void respondWith(int status, String body) {
        respondWith(ENDPOINT, status, body);
    }

    private void respondWith(String endpoint, int status, String body) {
        byte[] content = body.getBytes(UTF_8);
        server.createContext(endpoint, exchange -> {
            try (exchange) {
                received.set(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"), mapper.readTree(exchange.getRequestBody())));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, content.length);
                exchange.getResponseBody().write(content);
            }
        });
        server.start();
    }

    private KnowledgeEmbeddingClient client(String basePath) {
        var properties = new KnowledgeEmbeddingProperties(KnowledgeEmbeddingProperties.Provider.OPENAI_COMPATIBLE,
                baseUrl(basePath), "test-embedding-model", 2, API_KEY, Duration.ofSeconds(2), Duration.ofSeconds(5));
        embeddingClient = new KnowledgeEmbeddingClient(properties, mapper);
        return embeddingClient;
    }

    private URI baseUrl(String basePath) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + basePath);
    }

    private record RecordedRequest(String method, String path, String authorization, JsonNode body) {
    }
}
