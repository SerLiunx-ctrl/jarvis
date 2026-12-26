package com.serliunx.langchain.knowledge.controller;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.serliunx.langchain.framework.security.session.SessionService;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.Chunk;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.Claim;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexer;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexStage;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder;
import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 使用独立的 PostgreSQL 模式、Redis 实例和临时文件目录验证知识库接口及 Swagger 文档。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "springdoc.api-docs.enabled=true",
        "springdoc.swagger-ui.enabled=true",
        "spring.servlet.multipart.max-file-size=64KB",
        "jarvis.s3.enabled=false",
        "jarvis.knowledge.document-storage-bucket=",
        "jarvis.knowledge.index.enabled=false",
        "jarvis.knowledge.index.max-documents-per-poll=3"
})
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_REDIS_URL", matches = "rediss?://.+")
class AuthHttpTest {

    private static final String DATABASE_URL = System.getenv("JARVIS_TEST_DB_URL");
    private static final String DATABASE_USER = System.getenv("JARVIS_TEST_DB_USER");
    private static final String DATABASE_PASSWORD = System.getenv("JARVIS_TEST_DB_PASSWORD");
    private static final String REDIS_URL = System.getenv("JARVIS_TEST_REDIS_URL");
    private static final String SCHEMA = "jarvis_auth_test_" + UUID.randomUUID().toString().replace("-", "");

    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final String REGISTER = "/api/auth/register";
    private static final String LOGIN = "/api/auth/login";
    private static final String LOGOUT = "/api/auth/logout";
    private static final String ME = "/api/auth/me";
    private static final String ACCOUNT_APPEARANCE = "/api/account/settings/appearance";
    private static final String KNOWLEDGE_BASES = "/api/knowledge-bases";
    private static final String DOCUMENTS = KNOWLEDGE_BASES + "/documents";
    private static final String ACCOUNT_FILES = "/api/files";
    private static final String SEARCH = KNOWLEDGE_BASES + "/search";
    private static final String APPLICATIONS = "/api/applications";
    private static final String OPEN_KNOWLEDGE_BASES = "/api/open/v1/knowledge-bases";
    private static final String OPEN_DOCUMENTS = OPEN_KNOWLEDGE_BASES + "/documents";
    private static final String OPEN_SEARCH = OPEN_KNOWLEDGE_BASES + "/search";
    private static final String SEARCH_MODEL = "test-search-model";
    private static final String ALTERNATE_MODEL = "test-alternate-model";
    private static final String EMBEDDING_FAILURE_QUESTION = "向量服务不可用测试";
    private static final String MIXED_VERSION_QUESTION = "混合版本向量检索";
    private static final String SEARCH_CACHE_QUESTION = "缓存版本检索验收";
    private static final String SEARCH_CACHE_PREFIX = "jarvis:test:search:" + SCHEMA + ":";
    private static final AtomicInteger SEARCH_CACHE_EMBEDDINGS = new AtomicInteger();

    private static HttpServer embeddingStub;

    @TempDir
    static Path documentStorage;

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void configureTestEnvironment(DynamicPropertyRegistry properties) throws IOException {
        embeddingStub = startEmbeddingStub();
        String embeddingUrl = "http://127.0.0.1:" + embeddingStub.getAddress().getPort();
        properties.add("spring.datasource.url", () -> DATABASE_URL);
        properties.add("spring.datasource.username", () -> DATABASE_USER);
        properties.add("spring.datasource.password", () -> DATABASE_PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.url", () -> DATABASE_URL);
        properties.add("spring.flyway.user", () -> DATABASE_USER);
        properties.add("spring.flyway.password", () -> DATABASE_PASSWORD);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.create-schemas", () -> true);
        properties.add("spring.data.redis.url", () -> REDIS_URL);
        properties.add("jarvis.security.session.key-prefix", () -> "jarvis:test:session:" + SCHEMA + ":");
        properties.add("jarvis.knowledge.search-cache.key-prefix", () -> SEARCH_CACHE_PREFIX);
        properties.add("jarvis.knowledge.search-cache.ttl", () -> "5m");
        properties.add("jarvis.knowledge.document-storage-path", () -> documentStorage.toString());
        properties.add("jarvis.knowledge.embedding.provider", () -> "ollama");
        properties.add("jarvis.knowledge.embedding.base-url", () -> embeddingUrl);
        properties.add("jarvis.knowledge.embedding.model", () -> SEARCH_MODEL);
        properties.add("jarvis.knowledge.embedding.dimensions", () -> 3);
        properties.add("jarvis.knowledge.embedding.api-key", () -> "");
        properties.add("jarvis.knowledge.embedding.read-timeout", () -> "5s");
        properties.add("jarvis.knowledge.embedding.openai-compatible-base-url", () -> embeddingUrl + "/gateway");
        properties.add("jarvis.knowledge.embedding.openai-compatible-api-key", () -> "test-alternate-key");
        properties.add("jarvis.knowledge.index.chunk-size-characters", () -> 700);
        properties.add("jarvis.knowledge.index.chunk-overlap-characters", () -> 70);
    }

    @AfterAll
    static void removeTestSchema() throws SQLException {
        if (embeddingStub != null) {
            embeddingStub.stop(0);
        }
        CLIENT.close();
        try (var connection = DriverManager.getConnection(DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void registersAndAuthenticatesAnAccount() throws Exception {
        var invalidUsername = send(post(REGISTER, """
                {"username":"demo user","password":"test-password-123"}
                """));
        assertError(invalidUsername, 400, 2001, "用户名须由 3 至 32 个英文字母、数字或下划线组成");

        var invalidRegistration = send(post(REGISTER, """
                {"username":"demo_user","password":"short"}
                """));
        assertError(invalidRegistration, 400, 2002, "密码须至少包含 8 个字符，且最多占用 72 个 UTF-8 字节");

        String credentials = """
                {"username":"demo_user","password":"test-password-123"}
                """;
        var firstRegistration = CLIENT.sendAsync(post(REGISTER, credentials), HttpResponse.BodyHandlers.ofString());
        var secondRegistration = CLIENT.sendAsync(post(REGISTER, credentials), HttpResponse.BodyHandlers.ofString());
        var first = firstRegistration.get();
        var second = secondRegistration.get();
        assertThat(new int[]{first.statusCode(), second.statusCode()}).containsExactlyInAnyOrder(201, 409);

        var created = assertEnvelope(first.statusCode() == 201 ? first : second, 201, 200, "账号创建成功");
        assertError(first.statusCode() == 409 ? first : second, 409, 2003, "用户名已被使用");
        String accountId = created.read("$.data.id");
        assertThat(accountId).isNotBlank();
        assertThat(created.<String>read("$.data.username")).isEqualTo("demo_user");
        var createdAt = OffsetDateTime.parse(created.<String>read("$.data.createdAt")).toInstant();
        assertThat(created.jsonString()).doesNotContain("password", "test-password-123");

        var rejected = send(post(LOGIN, """
                {"username":"demo_user","password":"wrong-password"}
                """));
        assertError(rejected, 401, 2004, "用户名或密码不正确");
        var unknownUser = send(post(LOGIN, """
                {"username":"unknown_user","password":"test-password-123"}
                """));
        assertError(unknownUser, 401, 2004, "用户名或密码不正确");
        var missingCredentials = send(request(LOGIN).POST(HttpRequest.BodyPublishers.noBody()).build());
        assertError(missingCredentials, 401, 2004, "用户名或密码不正确");

        var login = send(post(LOGIN, credentials));
        assertThat(login.headers().firstValue("Cache-Control")).hasValue("no-store");
        var authentication = assertEnvelope(login, 200, 200, "登录成功");
        assertThat(authentication.<String>read("$.data.tokenType")).isEqualTo("Bearer");
        assertThat(authentication.<Number>read("$.data.expiresIn").longValue()).isPositive();
        String accessToken = authentication.read("$.data.accessToken");
        assertThat(accessToken).isNotBlank();

        var me = send(request(ME).header("Authorization", "Bearer " + accessToken).GET().build());
        var currentAccount = assertEnvelope(me, 200, 200, "查询成功");
        assertThat(currentAccount.<String>read("$.data.id")).isEqualTo(accountId);
        assertThat(currentAccount.<String>read("$.data.username")).isEqualTo("demo_user");
        assertThat(OffsetDateTime.parse(currentAccount.<String>read("$.data.createdAt")).toInstant())
                .isEqualTo(createdAt);

        var unknownRoute = send(request("/api/auth/missing-route")
                .header("Authorization", "Bearer " + accessToken).GET().build());
        assertThat(assertEnvelope(unknownRoute, 404, 1004).<Object>read("$.data")).isNull();

        var unsupportedMethod = send(request(ME).header("Authorization", "Bearer " + accessToken)
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertThat(assertEnvelope(unsupportedMethod, 405, 1005).<Object>read("$.data")).isNull();
        assertThat(unsupportedMethod.headers().firstValue("Allow"))
                .hasValueSatisfying(value -> assertThat(value).contains("GET"));
    }

    @Test
    void logsOutOnlyTheCurrentSession() throws Exception {
        var missingToken = send(request(LOGOUT).POST(HttpRequest.BodyPublishers.noBody()).build());
        assertError(missingToken, 401, 1001, "请提供 Bearer 访问令牌");

        String username = "logout_user";
        String currentToken = registerAndLogin(username);
        String otherToken = login(credentials(username));
        assertThat(currentToken).isNotEqualTo(otherToken);

        var authenticated = send(authenticatedRequest(ME, currentToken).GET().build());
        assertThat(assertEnvelope(authenticated, 200, 200, "查询成功").<String>read("$.data.username"))
                .isEqualTo(username);

        var logout = send(authenticatedRequest(LOGOUT, currentToken).POST(HttpRequest.BodyPublishers.noBody()).build());
        assertThat(assertEnvelope(logout, 200, 200, "退出登录成功").<Object>read("$.data")).isNull();

        var revoked = send(authenticatedRequest(ME, currentToken).GET().build());
        assertError(revoked, 401, 1002, "访问令牌无效或已过期");
        assertThat(revoked.headers().firstValue("WWW-Authenticate"))
                .hasValueSatisfying(value -> assertThat(value).startsWith("Bearer"));

        var loginWithOldToken = send(authenticatedRequest(LOGIN, currentToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(credentials(username))).build());
        assertThat(assertEnvelope(loginWithOldToken, 200, 200, "登录成功").<String>read("$.data.accessToken"))
                .isNotEqualTo(currentToken);

        var stillAuthenticated = send(authenticatedRequest(ME, otherToken).GET().build());
        assertThat(assertEnvelope(stillAuthenticated, 200, 200, "查询成功").<String>read("$.data.username"))
                .isEqualTo(username);
    }

    @Test
    void savesAppearanceAcrossSessionsAndKeepsAccountsIndependent() throws Exception {
        assertError(send(request(ACCOUNT_APPEARANCE).GET().build()), 401, 1001, "请提供 Bearer 访问令牌");
        assertError(send(request(ACCOUNT_APPEARANCE).PUT(HttpRequest.BodyPublishers.noBody()).build()),
                401, 1001, "请提供 Bearer 访问令牌");

        String username = "appearance_owner";
        String token = registerAndLogin(username);
        String otherToken = registerAndLogin("appearance_other");
        var initial = assertEnvelope(send(authenticatedRequest(ACCOUNT_APPEARANCE, token).GET().build()),
                200, 200, "外观偏好查询成功").<Map<String, Object>>read("$.data");
        assertThat(initial).containsOnlyKeys("themeMode", "accent", "lightTheme", "darkTheme");
        assertThat(initial.values()).containsOnlyNulls();

        var preferences = Map.of("themeMode", "system", "accent", "teal", "lightTheme", "high-contrast", "darkTheme", "dimmed");
        assertThat(assertEnvelope(send(applicationRequest("PUT", ACCOUNT_APPEARANCE, token, preferences)),
                200, 200, "外观偏好保存成功").<Map<String, Object>>read("$.data")).isEqualTo(preferences);

        for (var invalid : List.of(Map.of("themeMode", "night", "accent", "blue", "lightTheme", "default", "darkTheme", "dimmed"),
                Map.of("themeMode", "light", "accent", "blue", "lightTheme", "dimmed", "darkTheme", "default"),
                Map.of("themeMode", "dark", "accent", "orange", "lightTheme", "default", "darkTheme", "default"),
                Map.of("themeMode", "dark", "accent", "blue", "lightTheme", "default"))) {
            assertThat(assertEnvelope(send(applicationRequest("PUT", ACCOUNT_APPEARANCE, token, invalid)),
                    400, 1000).<Object>read("$.data")).isNull();
        }

        assertThat(assertEnvelope(send(authenticatedRequest(ACCOUNT_APPEARANCE, otherToken).GET().build()), 200, 200)
                .<Map<String, Object>>read("$.data")).isEqualTo(initial);
        var otherPreferences = Map.of("themeMode", "dark", "accent", "indigo", "lightTheme", "default", "darkTheme", "high-contrast");
        assertEnvelope(send(applicationRequest("PUT", ACCOUNT_APPEARANCE, otherToken, otherPreferences)), 200, 200);

        assertEnvelope(send(authenticatedRequest(LOGOUT, token).POST(HttpRequest.BodyPublishers.noBody()).build()), 200, 200);
        String newToken = login(credentials(username));
        assertThat(assertEnvelope(send(authenticatedRequest(ACCOUNT_APPEARANCE, newToken).GET().build()), 200, 200)
                .<Map<String, Object>>read("$.data")).isEqualTo(preferences);
        assertThat(assertEnvelope(send(authenticatedRequest(ACCOUNT_APPEARANCE, otherToken).GET().build()), 200, 200)
                .<Map<String, Object>>read("$.data")).isEqualTo(otherPreferences);

        var app = issueOpenCredentials(newToken, "只可访问已授权资源", List.of());
        assertError(send(openRequest(app, ACCOUNT_APPEARANCE).GET().build()), 401, 1001, "请提供 Bearer 访问令牌");
    }

    @Test
    void returnsChineseErrorsForMalformedJsonAndMissingOrInvalidTokens() throws Exception {
        var malformed = send(post(REGISTER, "{"));
        assertError(malformed, 400, 1000, "请求体格式错误，请检查 JSON 内容");

        var missingToken = send(request(ME).GET().build());
        assertError(missingToken, 401, 1001, "请提供 Bearer 访问令牌");
        assertThat(missingToken.headers().firstValue("WWW-Authenticate"))
                .hasValueSatisfying(value -> assertThat(value).startsWith("Bearer"));

        var invalidToken = send(request(ME).header("Authorization", "Bearer invalid-token").GET().build());
        assertError(invalidToken, 401, 1002, "访问令牌无效或已过期");
        assertThat(invalidToken.headers().firstValue("WWW-Authenticate"))
                .hasValueSatisfying(value -> assertThat(value).startsWith("Bearer"));
    }

    @Test
    void distinguishesMissingAccountFromMissingRoute(@Autowired SessionService sessionService) throws Exception {
        var session = sessionService.issue(UUID.randomUUID());
        var missingAccount = send(authenticatedRequest(ME, session.accessToken()).GET().build());
        assertError(missingAccount, 404, 2005, "账号不存在");
        assertError(send(authenticatedRequest(ACCOUNT_APPEARANCE, session.accessToken()).GET().build()),
                404, 2005, "账号不存在");
        var createWithoutAccount = send(createKnowledgeBase(session.accessToken(), "项目资料"));
        assertError(createWithoutAccount, 404, 2005, "账号不存在");
    }

    @Test
    void isolatesKnowledgeBaseCrudByOwner() throws Exception {
        var missingToken = send(request(KNOWLEDGE_BASES).GET().build());
        assertError(missingToken, 401, 1001, "请提供 Bearer 访问令牌");

        String ownerToken = registerAndLogin("knowledge_owner");
        String otherToken = registerAndLogin("knowledge_other");
        String invalidNameMessage = "知识库名称须包含 1 至 100 个字符";
        var blankName = send(createKnowledgeBase(ownerToken, " \t "));
        assertError(blankName, 400, 3001, invalidNameMessage);

        var ownerCreation = send(createKnowledgeBase(ownerToken, "  项目资料  "));
        var created = assertEnvelope(ownerCreation, 201, 200, "知识库创建成功");
        Map<String, Object> ownerKnowledgeBase = created.read("$.data");
        assertThat(ownerKnowledgeBase).containsOnlyKeys("id", "name", "enabled", "createdAt", "updatedAt", "embeddingProvider",
                        "embeddingModel", "embeddingDimensions", "chunkSizeCharacters", "chunkOverlapCharacters")
                .containsEntry("name", "项目资料")
                .containsEntry("enabled", true)
                .containsEntry("embeddingModel", SEARCH_MODEL)
                .containsEntry("chunkSizeCharacters", 700)
                .containsEntry("chunkOverlapCharacters", 70);
        String ownerId = created.read("$.data.id");
        String detailPath = KNOWLEDGE_BASES + "/detail" + knowledgeBaseQuery(ownerId);
        String deletePath = KNOWLEDGE_BASES + knowledgeBaseQuery(ownerId);
        var createdAt = OffsetDateTime.parse(created.<String>read("$.data.createdAt")).toInstant();
        var firstUpdatedAt = OffsetDateTime.parse(created.<String>read("$.data.updatedAt")).toInstant();
        assertThat(firstUpdatedAt).isEqualTo(createdAt);

        var otherCreation = send(createKnowledgeBase(otherToken, "个人资料"));
        String otherId = assertEnvelope(otherCreation, 201, 200, "知识库创建成功").read("$.data.id");
        var ownerList = getPage(KNOWLEDGE_BASES, ownerToken, 1, 20, 1);
        var otherList = getPage(KNOWLEDGE_BASES, otherToken, 1, 20, 1);
        assertThat(ownerList.<List<String>>read("$.data.records[*].id"))
                .containsExactly(ownerId);
        assertThat(ownerList.<Map<String, Object>>read("$.data.records[0]"))
                .containsAllEntriesOf(ownerKnowledgeBase)
                .containsEntry("documentCount", 0)
                .containsEntry("applications", List.of());
        assertThat(otherList.<List<String>>read("$.data.records[*].id"))
                .containsExactly(otherId);
        assertThat(getPage(KNOWLEDGE_BASES + "?page=2&size=1", ownerToken, 2, 1, 1)
                .<List<Object>>read("$.data.records")).isEmpty();
        assertInvalidPagination(KNOWLEDGE_BASES + "?page=0", ownerToken);

        String notFoundMessage = "知识库不存在";
        var otherDetail = send(authenticatedRequest(detailPath, otherToken).GET().build());
        assertError(otherDetail, 404, 3002, notFoundMessage);
        var otherUpdate = send(updateKnowledgeBase(ownerId, otherToken, Map.of("name", "越权修改")));
        assertError(otherUpdate, 404, 3002, notFoundMessage);
        var otherDeletion = send(authenticatedRequest(deletePath, otherToken).DELETE().build());
        assertError(otherDeletion, 404, 3002, notFoundMessage);

        assertError(send(writeKnowledgeBase("PUT", ownerToken, Map.of("name", "缺少标识"))),
                400, 1000, "知识库标识不能为空");
        assertError(send(updateKnowledgeBase("invalid-id", ownerToken, Map.of("name", "无效标识"))),
                400, 1000, "知识库标识格式无效");
        var overlongName = send(updateKnowledgeBase(ownerId, ownerToken, Map.of("name", "字".repeat(101))));
        assertError(overlongName, 400, 3001, invalidNameMessage);
        var ownerDetail = send(authenticatedRequest(detailPath, ownerToken).GET().build());
        assertThat(assertEnvelope(ownerDetail, 200, 200, "查询成功").<Map<String, Object>>read("$.data"))
                .isEqualTo(ownerKnowledgeBase);

        var ownerUpdate = send(updateKnowledgeBase(ownerId, ownerToken, Map.of("name", "更新后的资料")));
        var updated = assertEnvelope(ownerUpdate, 200, 200, "知识库名称修改成功");
        assertThat(updated.<String>read("$.data.id")).isEqualTo(ownerId);
        assertThat(updated.<String>read("$.data.name")).isEqualTo("更新后的资料");
        assertThat(OffsetDateTime.parse(updated.<String>read("$.data.createdAt")).toInstant()).isEqualTo(createdAt);
        assertThat(OffsetDateTime.parse(updated.<String>read("$.data.updatedAt")).toInstant()).isAfter(firstUpdatedAt);
        var updatedDetail = send(authenticatedRequest(detailPath, ownerToken).GET().build());
        assertThat(assertEnvelope(updatedDetail, 200, 200, "查询成功").<String>read("$.data.name"))
                .isEqualTo("更新后的资料");

        var ownerDeletion = send(authenticatedRequest(deletePath, ownerToken).DELETE().build());
        assertThat(assertEnvelope(ownerDeletion, 200, 200, "知识库删除成功").<Object>read("$.data")).isNull();
        var deletedDetail = send(authenticatedRequest(detailPath, ownerToken).GET().build());
        assertError(deletedDetail, 404, 3002, notFoundMessage);
        assertThat(getPage(KNOWLEDGE_BASES, ownerToken, 1, 20, 0).<List<Object>>read("$.data.records")).isEmpty();
    }

    @Test
    void filtersKnowledgeBasesBeforePaginationAndScopesOptionsToTheirOwner(@Autowired JdbcTemplate database) throws Exception {
        String owner = registerAndLogin("knowledge_filter_owner");
        String other = registerAndLogin("knowledge_filter_other");
        String first = assertEnvelope(send(createKnowledgeBase(owner, "Agent 手册一")), 201, 200).read("$.data.id");
        String second = assertEnvelope(send(createKnowledgeBase(owner, "Agent 手册二")), 201, 200).read("$.data.id");
        String unbound = assertEnvelope(send(writeKnowledgeBase("POST", owner,
                Map.of("name", "Agent 参考资料", "embeddingModel", "bge-m3"))), 201, 200).read("$.data.id");
        String foreign = assertEnvelope(send(writeKnowledgeBase("POST", other,
                Map.of("name", "Agent 外部资料", "embeddingModel", "foreign-model"))), 201, 200).read("$.data.id");
        var ownerApp = issueOpenCredentials(owner, "筛选测试应用", List.of(first, second));
        var foreignApp = issueOpenCredentials(other, "其他账号的应用", List.of(foreign));
        database.update("UPDATE knowledge_base SET embedding_model = NULL WHERE id = ?", UUID.fromString(first));

        String query = KNOWLEDGE_BASES + "?name=agent&embeddingModel=" + SEARCH_MODEL + "&appId=" + ownerApp.appId() + "&size=1";
        var firstPage = getPage(query + "&page=1", owner, 1, 1, 2);
        var secondPage = getPage(query + "&page=2", owner, 2, 1, 2);
        assertThat(List.of(firstPage.<String>read("$.data.records[0].id"), secondPage.<String>read("$.data.records[0].id")))
                .containsExactlyInAnyOrder(first, second);
        assertThat(getPage(query + "&page=3", owner, 3, 1, 2).<List<Object>>read("$.data.records")).isEmpty();
        assertThat(getPage(KNOWLEDGE_BASES + "?embeddingModel=bge-m3&bound=false", owner, 1, 20, 1)
                .<List<String>>read("$.data.records[*].id")).containsExactly(unbound);
        assertThat(getPage(KNOWLEDGE_BASES + "?appId=" + foreignApp.appId(), owner, 1, 20, 0)
                .<List<Object>>read("$.data.records")).isEmpty();
        var invalid = authenticatedRequest(KNOWLEDGE_BASES + "?bound=false&appId=" + ownerApp.appId(), owner).GET().build();
        assertError(send(invalid), 400, 1000, "筛选未绑定知识库时不能指定应用");

        var options = assertEnvelope(send(authenticatedRequest(KNOWLEDGE_BASES + "/filter-options", owner).GET().build()), 200, 200);
        assertThat(options.<List<String>>read("$.data.embeddingModels")).containsExactlyInAnyOrder(SEARCH_MODEL, "bge-m3");
        assertThat(options.<List<String>>read("$.data.applications[*].appId")).containsExactly(ownerApp.appId());
    }

    @Test
    void managesOnlyOwnedApplicationsAndReturnsKeysOnlyWhenIssued() throws Exception {
        String ownerToken = registerAndLogin("application_owner");
        String otherToken = registerAndLogin("application_other");
        String ownedKnowledgeBase = createDocumentKnowledgeBase(ownerToken);
        String otherKnowledgeBase = createDocumentKnowledgeBase(otherToken);

        var creation = send(applicationRequest("POST", APPLICATIONS, ownerToken,
                Map.of("name", "对外查询应用", "knowledgeBaseIds", List.of(ownedKnowledgeBase))));
        assertThat(creation.headers().firstValue("Cache-Control")).hasValue("no-store");
        var created = assertEnvelope(creation, 201, 200);
        assertThat(created.<Map<String, Object>>read("$.data")).containsOnlyKeys("application", "appKey");
        String key = created.read("$.data.appKey");
        assertThat(key).isNotBlank();
        String appId = created.read("$.data.application.appId");
        assertThat(appId).isNotBlank();
        String detail = APPLICATIONS + "/detail?appId=" + appId;
        String deletion = APPLICATIONS + "?appId=" + appId;
        Map<String, Object> metadata = created.read("$.data.application");
        assertThat(metadata).containsOnlyKeys("appId", "name", "enabled", "createdAt", "knowledgeBaseIds")
                .containsEntry("name", "对外查询应用")
                .containsEntry("enabled", true)
                .containsEntry("knowledgeBaseIds", List.of(ownedKnowledgeBase));

        assertThat(assertEnvelope(send(authenticatedRequest(detail, ownerToken).GET().build()), 200, 200)
                .<Map<String, Object>>read("$.data")).isEqualTo(metadata);
        assertThat(getPage(APPLICATIONS + "?page=1&size=1", ownerToken, 1, 1, 1, "应用列表查询成功")
                .<List<Map<String, Object>>>read("$.data.records")).containsExactly(metadata);
        assertThat(getPage(APPLICATIONS, otherToken, 1, 20, 0, "应用列表查询成功")
                .<List<Object>>read("$.data.records")).isEmpty();

        assertThat(send(authenticatedRequest(detail, otherToken).GET().build()).statusCode()).isEqualTo(404);
        assertThat(send(authenticatedRequest(deletion, otherToken).DELETE().build()).statusCode()).isEqualTo(404);
        assertThat(send(applicationRequest("PUT", APPLICATIONS, otherToken, Map.of("appId", appId, "enabled", false)))
                .statusCode()).isEqualTo(404);
        assertThat(send(applicationRequest("POST", APPLICATIONS + "/rotate-key", otherToken, Map.of("appId", appId)))
                .statusCode()).isEqualTo(404);
        assertThat(send(applicationRequest("POST", APPLICATIONS, ownerToken,
                Map.of("name", "跨账号知识库", "knowledgeBaseIds", List.of(otherKnowledgeBase)))).statusCode()).isEqualTo(404);
        assertThat(send(applicationRequest("PUT", APPLICATIONS, ownerToken,
                Map.of("appId", appId, "knowledgeBaseIds", List.of(otherKnowledgeBase)))).statusCode()).isEqualTo(404);

        var updated = assertEnvelope(send(applicationRequest("PUT", APPLICATIONS, ownerToken,
                Map.of("appId", appId, "name", "更新后的应用"))), 200, 200);
        assertThat(updated.<Map<String, Object>>read("$.data")).containsOnlyKeys("appId", "name", "enabled", "createdAt", "knowledgeBaseIds")
                .containsEntry("name", "更新后的应用")
                .containsEntry("knowledgeBaseIds", List.of(ownedKnowledgeBase));
        assertThat(assertEnvelope(send(authenticatedRequest(deletion, ownerToken).DELETE().build()), 200, 200)
                .<Object>read("$.data")).isNull();
        assertThat(send(authenticatedRequest(detail, ownerToken).GET().build()).statusCode()).isEqualTo(404);
        assertInvalidAppCredentials(send(appCredentialsRequest(OPEN_KNOWLEDGE_BASES, appId, key).GET().build()));
        assertThat(getPage(APPLICATIONS, ownerToken, 1, 20, 0, "应用列表查询成功")
                .<List<Object>>read("$.data.records")).isEmpty();
    }

    @Test
    void scopesOpenCatalogAndSearchToActiveApplicationCredentials(@Autowired JdbcTemplate database,
                                                                  @Autowired KnowledgeDocumentIndexRepository repository) throws Exception {
        String token = registerAndLogin("open_application_owner");
        String otherToken = registerAndLogin("open_application_other");
        String enabledKnowledgeBase = createDocumentKnowledgeBase(token);
        String unboundKnowledgeBase = createDocumentKnowledgeBase(token);
        String foreignKnowledgeBase = createDocumentKnowledgeBase(otherToken);
        String documentId = uploadSearchDocument(enabledKnowledgeBase, token, "open-api-guide.md");
        String question = "开放接口检索说明";
        publishTestChunks(database, repository, enabledKnowledgeBase, documentId, new EmbeddingProfile("ollama", SEARCH_MODEL, 3),
                List.of(new Chunk(0, question, null, new float[]{1, 0, 0})));

        var created = assertEnvelope(send(applicationRequest("POST", APPLICATIONS, token, Map.of("name", "API 调用方"))), 201, 200);
        String appId = created.read("$.data.application.appId");
        String originalKey = created.read("$.data.appKey");
        assertThat(openCatalog(appId, originalKey, 0).<List<Object>>read("$.data.records")).isEmpty();
        assertError(openSearch(appId, originalKey, enabledKnowledgeBase, question), 404, 3002, "知识库不存在");
        assertEnvelope(send(applicationRequest("PUT", APPLICATIONS, token,
                Map.of("appId", appId, "knowledgeBaseIds", List.of(enabledKnowledgeBase)))), 200, 200);

        assertThat(openCatalog(appId, originalKey, 1).<List<Map<String, Object>>>read("$.data.records"))
                .containsExactly(Map.of("id", enabledKnowledgeBase, "name", "文档测试知识库"));
        var hits = assertEnvelope(openSearch(appId, originalKey, enabledKnowledgeBase, question), 200, 200, "检索成功");
        assertThat(hits.<List<String>>read("$.data.records[*].documentId")).containsExactly(documentId);
        assertThat(hits.<String>read("$.data.records[0].content")).isEqualTo(question);
        assertError(openSearch(appId, originalKey, unboundKnowledgeBase, question), 404, 3002, "知识库不存在");
        assertError(openSearch(appId, originalKey, foreignKnowledgeBase, question), 404, 3002, "知识库不存在");

        assertInvalidAppCredentials(send(authenticatedRequest(OPEN_KNOWLEDGE_BASES, token).GET().build()));
        assertInvalidAppCredentials(send(appCredentialsRequest(OPEN_KNOWLEDGE_BASES, appId, "wrong-key").GET().build()));
        assertInvalidAppCredentials(send(request(OPEN_KNOWLEDGE_BASES).header("X-App-Id", appId).GET().build()));
        assertInvalidAppCredentials(send(appCredentialsRequest(OPEN_KNOWLEDGE_BASES, appId, originalKey)
                .header("X-App-Key", originalKey).GET().build()));
        assertError(send(appCredentialsRequest(APPLICATIONS, appId, originalKey).GET().build()),
                401, 1001, "请提供 Bearer 访问令牌");

        var rotated = assertEnvelope(send(applicationRequest("POST", APPLICATIONS + "/rotate-key", token, Map.of("appId", appId))),
                200, 200);
        assertThat(rotated.<Map<String, Object>>read("$.data")).containsOnlyKeys("application", "appKey");
        assertThat(rotated.<String>read("$.data.application.appId")).isEqualTo(appId);
        String nextKey = rotated.read("$.data.appKey");
        assertThat(nextKey).isNotBlank().isNotEqualTo(originalKey);
        assertInvalidAppCredentials(send(appCredentialsRequest(OPEN_KNOWLEDGE_BASES, appId, originalKey).GET().build()));
        openCatalog(appId, nextKey, 1);

        var disabled = assertEnvelope(send(updateKnowledgeBase(enabledKnowledgeBase, token, Map.of("enabled", false))), 200, 200);
        assertThat(disabled.<Boolean>read("$.data.enabled")).isFalse();
        assertThat(openCatalog(appId, nextKey, 0).<List<Object>>read("$.data.records")).isEmpty();
        assertError(openSearch(appId, nextKey, enabledKnowledgeBase, question), 404, 3002, "知识库不存在");
        String detail = KNOWLEDGE_BASES + "/detail" + knowledgeBaseQuery(enabledKnowledgeBase);
        assertThat(assertEnvelope(send(authenticatedRequest(detail, token).GET().build()), 200, 200)
                .<Boolean>read("$.data.enabled")).isFalse();
        assertThat(assertEnvelope(search(enabledKnowledgeBase, token, question, 1), 200, 200)
                .<List<String>>read("$.data.records[*].documentId")).containsExactly(documentId);

        assertEnvelope(send(updateKnowledgeBase(enabledKnowledgeBase, token, Map.of("enabled", true))), 200, 200);
        openCatalog(appId, nextKey, 1);
        assertThat(assertEnvelope(openSearch(appId, nextKey, enabledKnowledgeBase, question), 200, 200)
                .<List<String>>read("$.data.records[*].documentId")).containsExactly(documentId);

        var inactive = assertEnvelope(send(applicationRequest("PUT", APPLICATIONS, token, Map.of("appId", appId, "enabled", false))),
                200, 200);
        assertThat(inactive.<Boolean>read("$.data.enabled")).isFalse();
        assertInvalidAppCredentials(send(appCredentialsRequest(OPEN_KNOWLEDGE_BASES, appId, nextKey).GET().build()));
        assertInvalidAppCredentials(openSearch(appId, nextKey, enabledKnowledgeBase, question));
    }

    @Test
    void managesOpenKnowledgeBasesOnlyWithinApplicationGrants() throws Exception {
        String ownerToken = registerAndLogin("open_kb_write_owner");
        String otherToken = registerAndLogin("open_kb_write_other");
        String unbound = createDocumentKnowledgeBase(ownerToken);
        String foreign = createDocumentKnowledgeBase(otherToken);
        var app = issueOpenCredentials(ownerToken, "知识库管理应用", List.of());
        var sibling = issueOpenCredentials(ownerToken, "同账号的另一应用", List.of());

        assertInvalidAppCredentials(send(applicationRequest("POST", OPEN_KNOWLEDGE_BASES, ownerToken,
                Map.of("name", "仅允许应用凭据的开放接口"))));
        var creation = openWrite(app, "POST", OPEN_KNOWLEDGE_BASES,
                Map.of("name", "由应用创建", "chunkSizeCharacters", 300, "chunkOverlapCharacters", 30));
        String knowledgeBaseId = assertEnvelope(creation, 201, 200).read("$.data.id");
        String detail = OPEN_KNOWLEDGE_BASES + "/detail" + knowledgeBaseQuery(knowledgeBaseId);
        String deletion = OPEN_KNOWLEDGE_BASES + knowledgeBaseQuery(knowledgeBaseId);
        assertThat(openCatalog(app.appId(), app.appKey(), 1).<List<String>>read("$.data.records[*].id"))
                .containsExactly(knowledgeBaseId);
        assertThat(openCatalog(sibling.appId(), sibling.appKey(), 0).<List<Object>>read("$.data.records")).isEmpty();
        assertError(send(openRequest(sibling, detail).GET().build()), 404, 3002, "知识库不存在");
        var metadata = assertEnvelope(send(openRequest(app, detail).GET().build()), 200, 200);
        assertThat(metadata.<Map<String, Object>>read("$.data")).containsEntry("name", "由应用创建")
                .containsEntry("chunkSizeCharacters", 300).containsEntry("enabled", true);
        assertThat(metadata.<Map<String, Object>>read("$.data")).doesNotContainKeys("ownerAccountId", "appKey");

        var updated = assertEnvelope(openWrite(app, "PUT", OPEN_KNOWLEDGE_BASES,
                Map.of("knowledgeBaseId", knowledgeBaseId, "name", "由应用修改")), 200, 200);
        assertThat(updated.<Map<String, Object>>read("$.data")).containsEntry("name", "由应用修改")
                .containsEntry("chunkOverlapCharacters", 30);
        assertThat(assertEnvelope(openWrite(app, "PUT", OPEN_KNOWLEDGE_BASES,
                Map.of("knowledgeBaseId", knowledgeBaseId, "enabled", false)), 400, 1000).<Object>read("$.data")).isNull();

        for (String inaccessible : List.of(unbound, foreign)) {
            assertError(openWrite(app, "PUT", OPEN_KNOWLEDGE_BASES,
                    Map.of("knowledgeBaseId", inaccessible, "name", "越权修改")), 404, 3002, "知识库不存在");
            assertError(send(openRequest(app, OPEN_KNOWLEDGE_BASES + knowledgeBaseQuery(inaccessible)).DELETE().build()),
                    404, 3002, "知识库不存在");
        }
        assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, ownerToken, Map.of("enabled", false))), 200, 200);
        assertError(send(openRequest(app, detail).GET().build()), 404, 3002, "知识库不存在");
        assertError(send(openRequest(app, deletion).DELETE().build()), 404, 3002, "知识库不存在");
        assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, ownerToken, Map.of("enabled", true))), 200, 200);
        assertThat(assertEnvelope(send(openRequest(app, deletion).DELETE().build()), 200, 200).<Object>read("$.data")).isNull();
        assertThat(openCatalog(app.appId(), app.appKey(), 0).<List<Object>>read("$.data.records")).isEmpty();
        assertError(send(openRequest(app, detail).GET().build()), 404, 3002, "知识库不存在");
        assertThat(getPage(KNOWLEDGE_BASES, ownerToken, 1, 20, 1).<List<String>>read("$.data.records[*].id"))
                .containsExactly(unbound);
    }

    @Test
    void managesOpenDocumentsAndPaginatesChunksUnderTheAuthorizedKnowledgeBase(
            @Autowired JdbcTemplate database, @Autowired KnowledgeDocumentIndexRepository repository) throws Exception {
        String token = registerAndLogin("open_document_write_owner");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String otherGrantedKnowledgeBase = createDocumentKnowledgeBase(token);
        String unboundKnowledgeBase = createDocumentKnowledgeBase(token);
        var app = issueOpenCredentials(token, "文档管理应用", List.of(knowledgeBaseId, otherGrantedKnowledgeBase));
        byte[] content = "# 接入说明\n\n应用上传并分页读取文档切片。".getBytes(UTF_8);
        var upload = multipartDocumentUpload(openRequest(app, OPEN_DOCUMENTS), knowledgeBaseId,
                "open-api-upload.md", "text/markdown", content, 300, 30);
        var metadata = assertEnvelope(send(upload), 201, 200);
        assertThat(metadata.<Map<String, Object>>read("$.data")).containsEntry("status", "PENDING")
                .containsEntry("chunkSizeCharacters", 300).containsEntry("chunkOverlapCharacters", 30);
        String documentId = metadata.read("$.data.id");
        String query = documentQuery(knowledgeBaseId, documentId);
        String detail = OPEN_DOCUMENTS + "/detail" + query;
        assertThat(assertEnvelope(send(openRequest(app, detail).GET().build()), 200, 200)
                .<String>read("$.data.id")).isEqualTo(documentId);
        var page = assertEnvelope(send(openRequest(app, OPEN_DOCUMENTS + knowledgeBaseQuery(knowledgeBaseId) + "&page=1&size=1")
                .GET().build()), 200, 200);
        assertThat(page.<List<String>>read("$.data.records[*].id")).containsExactly(documentId);
        assertThat(page.<Number>read("$.data.total").intValue()).isEqualTo(1);

        publishTestChunks(database, repository, knowledgeBaseId, documentId, new EmbeddingProfile("ollama", SEARCH_MODEL, 3),
                List.of(new Chunk(0, "接入说明", "接入", new float[]{1, 0, 0}),
                        new Chunk(1, "切片分页", "接入", new float[]{1, 0, 0})));
        var chunks = assertEnvelope(send(openRequest(app, OPEN_DOCUMENTS + "/chunks" + query + "&page=2&size=1")
                .GET().build()), 200, 200);
        assertThat(chunks.<List<String>>read("$.data.records[*].content")).containsExactly("切片分页");
        assertThat(chunks.<Number>read("$.data.total").intValue()).isEqualTo(2);
        assertError(send(openRequest(app, OPEN_DOCUMENTS + "/detail" + documentQuery(otherGrantedKnowledgeBase, documentId))
                .GET().build()), 404, 4003, "文档不存在");
        assertError(send(openRequest(app, OPEN_DOCUMENTS + "/chunks" + documentQuery(unboundKnowledgeBase, documentId))
                .GET().build()), 404, 3002, "知识库不存在");
        assertError(send(multipartDocumentUpload(openRequest(app, OPEN_DOCUMENTS), unboundKnowledgeBase,
                "unbound.md", "text/markdown", content, null, null)), 404, 3002, "知识库不存在");

        assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, token, Map.of("enabled", false))), 200, 200);
        assertError(send(openRequest(app, OPEN_DOCUMENTS + query).DELETE().build()), 404, 3002, "知识库不存在");
        assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, token, Map.of("enabled", true))), 200, 200);
        assertThat(assertEnvelope(send(openRequest(app, OPEN_DOCUMENTS + query).DELETE().build()), 200, 200)
                .<Object>read("$.data")).isNull();
        assertError(send(openRequest(app, detail).GET().build()), 404, 4003, "文档不存在");
    }

    @Test
    void unlinksDocumentsOnlyForTheKnowledgeBaseOwnerAndRetainsOriginalFiles() throws Exception {
        String ownerToken = registerAndLogin("document_owner");
        String otherToken = registerAndLogin("document_other");
        Path directory = accountFileDirectory(ownerToken);
        String knowledgeBaseId = createDocumentKnowledgeBase(ownerToken);
        String documents = DOCUMENTS + knowledgeBaseQuery(knowledgeBaseId);

        assertError(send(request(documents).GET().build()), 401, 1001, "请提供 Bearer 访问令牌");

        byte[] text = "知识库文档\n保留原始字节。\r\n".getBytes(UTF_8);
        var textUpload = send(documentUpload(knowledgeBaseId, ownerToken, "notes.txt", "text/plain", text));
        var created = assertEnvelope(textUpload, 201, 200, "文档上传成功");
        String textId = created.read("$.data.id");
        String textFileId = created.read("$.data.fileId");
        String textDetail = DOCUMENTS + "/detail" + documentQuery(knowledgeBaseId, textId);
        String textDelete = DOCUMENTS + documentQuery(knowledgeBaseId, textId);
        Path textFile = directory.resolve(UUID.fromString(textFileId).toString());
        Map<String, Object> metadata = created.read("$.data");
        assertThat(metadata).containsOnlyKeys("id", "knowledgeBaseId", "fileId", "fileName", "format", "sizeBytes", "status",
                        "createdAt", "indexAttempts", "chunkCount", "indexedAt", "indexError", "indexProgress", "embeddingProvider",
                        "embeddingModel", "embeddingDimensions", "chunkSizeCharacters", "chunkOverlapCharacters")
                .containsEntry("knowledgeBaseId", knowledgeBaseId)
                .containsEntry("fileName", "notes.txt")
                .containsEntry("format", "TXT")
                .containsEntry("status", "PENDING")
                .containsEntry("indexAttempts", 0)
                .containsEntry("chunkCount", null)
                .containsEntry("indexedAt", null)
                .containsEntry("indexError", null)
                .containsEntry("embeddingProvider", "ollama")
                .containsEntry("embeddingModel", SEARCH_MODEL)
                .containsEntry("embeddingDimensions", 3)
                .containsEntry("chunkSizeCharacters", 700)
                .containsEntry("chunkOverlapCharacters", 70);
        assertThat(created.<Number>read("$.data.sizeBytes").longValue()).isEqualTo(text.length);
        assertThat(created.<String>read("$.data.createdAt")).isNotBlank();
        assertThat(Files.readAllBytes(textFile)).containsExactly(text);

        byte[] markdown = "# 文档说明\n\n- 内容示例\n".getBytes(UTF_8);
        var markdownUpload = send(documentUpload(knowledgeBaseId, ownerToken, "guide.markdown", "text/markdown", markdown));
        var secondDocument = assertEnvelope(markdownUpload, 201, 200, "文档上传成功");
        String markdownId = secondDocument.read("$.data.id");
        String markdownFileId = secondDocument.read("$.data.fileId");
        Path markdownFile = directory.resolve(UUID.fromString(markdownFileId).toString());
        assertThat(secondDocument.<String>read("$.data.format")).isEqualTo("MARKDOWN");
        assertThat(Files.readAllBytes(markdownFile)).containsExactly(markdown);

        assertError(send(authenticatedRequest(documents, otherToken).GET().build()), 404, 3002, "知识库不存在");
        assertError(send(authenticatedRequest(textDetail, otherToken).GET().build()), 404, 3002, "知识库不存在");
        assertError(send(documentUpload(knowledgeBaseId, otherToken, "other.txt", "text/plain", text)), 404, 3002, "知识库不存在");
        assertError(send(authenticatedRequest(textDelete, otherToken).DELETE().build()), 404, 3002, "知识库不存在");

        String otherKnowledgeBaseId = createDocumentKnowledgeBase(ownerToken);
        String wrongDocument = documentQuery(otherKnowledgeBaseId, textId);
        assertError(send(authenticatedRequest(DOCUMENTS + "/detail" + wrongDocument, ownerToken).GET().build()),
                404, 4003, "文档不存在");
        assertError(send(authenticatedRequest(DOCUMENTS + wrongDocument, ownerToken).DELETE().build()), 404, 4003, "文档不存在");

        assertThat(getPage(documents, ownerToken, 1, 20, 2).<List<String>>read("$.data.records[*].id"))
                .containsExactlyInAnyOrder(textId, markdownId);
        assertThat(getPage(documents + "&page=2&size=1", ownerToken, 2, 1, 2)
                .<List<String>>read("$.data.records[*].id")).containsExactly(textId);
        String documentFilter = documents + "&name=NOTES&format=txt&status=pending&size=1";
        assertThat(getPage(documentFilter, ownerToken, 1, 1, 1).<List<String>>read("$.data.records[*].id")).containsExactly(textId);
        assertThat(getPage(documentFilter + "&page=2", ownerToken, 2, 1, 1).<List<Object>>read("$.data.records")).isEmpty();
        assertThat(getPage(documents + "&format=TXT&status=FAILED", ownerToken, 1, 20, 0)
                .<List<Object>>read("$.data.records")).isEmpty();
        assertError(send(authenticatedRequest(documentFilter, otherToken).GET().build()), 404, 3002, "知识库不存在");
        assertEnvelope(send(authenticatedRequest(documents + "&status=invalid", ownerToken).GET().build()), 400, 1000);
        assertInvalidPagination(documents + "&size=101", ownerToken);
        var detail = send(authenticatedRequest(textDetail, ownerToken).GET().build());
        assertThat(assertEnvelope(detail, 200, 200, "查询成功").<Map<String, Object>>read("$.data")).isEqualTo(metadata);
        assertThat(Files.readAllBytes(textFile)).containsExactly(text);

        var deletion = send(authenticatedRequest(textDelete, ownerToken).DELETE().build());
        assertThat(assertEnvelope(deletion, 200, 200, "文档删除成功").<Object>read("$.data")).isNull();
        assertThat(Files.readAllBytes(textFile)).containsExactly(text);
        assertError(send(authenticatedRequest(textDetail, ownerToken).GET().build()), 404, 4003, "文档不存在");

        var knowledgeBaseDeletion = send(authenticatedRequest(KNOWLEDGE_BASES + knowledgeBaseQuery(knowledgeBaseId),
                ownerToken).DELETE().build());
        assertEnvelope(knowledgeBaseDeletion, 200, 200, "知识库删除成功");
        assertThat(Files.readAllBytes(markdownFile)).containsExactly(markdown);
        assertThat(getFilePage(ACCOUNT_FILES + "?referenced=false", ownerToken, 1, 20, 2).<List<String>>read("$.data.records[*].id"))
                .containsExactlyInAnyOrder(textFileId, markdownFileId);
        assertError(send(authenticatedRequest(documents, ownerToken).GET().build()), 404, 3002, "知识库不存在");
    }

    @Test
    void reusesAccountFilesAcrossKnowledgeBasesUntilTheirReferencesAreRemoved(@Autowired JdbcTemplate database,
                                                                              @Autowired ApplicationContext applicationContext) throws Exception {
        String owner = registerAndLogin("reusable_file_owner");
        String other = registerAndLogin("reusable_file_other");
        String unownedLibrary = createDocumentKnowledgeBase(other);
        Path directory = accountFileDirectory(owner);
        byte[] content = "共享文档\n同一份原文件可以在两个知识库中独立索引。\n".getBytes(UTF_8);
        var uploaded = uploadAccountFile(owner, "guide.txt", "text/plain", content);
        String fileId = uploaded.read("$.data.id");
        String fileQuery = "?fileId=" + fileId;
        Path payload = directory.resolve(fileId);
        assertThat(uploaded.<Map<String, Object>>read("$.data"))
                .containsOnlyKeys("id", "fileName", "format", "sizeBytes", "createdAt", "updatedAt", "referenceCount", "references")
                .containsEntry("fileName", "guide.txt").containsEntry("format", "TXT")
                .containsEntry("referenceCount", 0).containsEntry("references", List.of());
        assertThat(Files.readAllBytes(payload)).containsExactly(content);
        String spareId = uploadAccountFile(owner, "spare.md", "text/markdown", "# 未引用文档".getBytes(UTF_8)).read("$.data.id");
        assertThat(getFilePage(ACCOUNT_FILES + "?page=1&size=1", owner, 1, 1, 2).<List<String>>read("$.data.records[*].id"))
                .containsExactly(spareId);
        assertThat(getFilePage(ACCOUNT_FILES + "?name=GUIDE&format=TXT&referenced=false", owner, 1, 20, 1)
                .<List<String>>read("$.data.records[*].id")).containsExactly(fileId);
        assertThat(getFilePage(ACCOUNT_FILES + "?name=GUIDE&format=MARKDOWN", owner, 1, 20, 0)
                .<List<Object>>read("$.data.records")).isEmpty();
        assertThat(getFilePage(ACCOUNT_FILES, other, 1, 20, 0).<List<Object>>read("$.data.records")).isEmpty();

        String fileDetail = ACCOUNT_FILES + "/detail" + fileQuery;
        String downloadPath = ACCOUNT_FILES + "/download" + fileQuery;
        assertError(send(authenticatedRequest(fileDetail, other).GET().build()), 404, 6001, "文件不存在");
        assertError(send(authenticatedRequest(downloadPath, other).GET().build()), 404, 6001, "文件不存在");
        assertError(send(applicationRequest("PUT", ACCOUNT_FILES, other, Map.of("fileId", fileId, "fileName", "other.txt"))),
                404, 6001, "文件不存在");
        assertError(send(authenticatedRequest(ACCOUNT_FILES + fileQuery, other).DELETE().build()), 404, 6001, "文件不存在");
        assertError(send(applicationRequest("POST", DOCUMENTS + "/link", other,
                Map.of("knowledgeBaseId", unownedLibrary, "fileId", fileId))), 404, 6001, "文件不存在");
        assertError(send(writeKnowledgeBase("POST", other, Map.of("name", "无权使用文件", "fileIds", List.of(fileId)))),
                404, 6001, "文件不存在");
        getPage(KNOWLEDGE_BASES, other, 1, 20, 1);

        var firstLibrary = assertEnvelope(send(writeKnowledgeBase("POST", owner,
                Map.of("name", "首个引用库", "fileIds", List.of(fileId)))), 201, 200, "知识库创建成功");
        String firstKnowledgeBaseId = firstLibrary.read("$.data.id");
        var firstDocument = getPage(DOCUMENTS + knowledgeBaseQuery(firstKnowledgeBaseId), owner, 1, 20, 1);
        assertThat(firstDocument.<String>read("$.data.records[0].fileId")).isEqualTo(fileId);
        String firstDocumentId = firstDocument.read("$.data.records[0].id");
        String secondKnowledgeBaseId = createDocumentKnowledgeBase(owner);
        var link = applicationRequest("POST", DOCUMENTS + "/link", owner,
                Map.of("knowledgeBaseId", secondKnowledgeBaseId, "fileId", fileId, "chunkSizeCharacters", 80, "chunkOverlapCharacters", 8));
        var secondDocument = assertEnvelope(send(link), 201, 200);
        String secondDocumentId = secondDocument.read("$.data.id");
        assertThat(secondDocumentId).isNotEqualTo(firstDocumentId);
        assertThat(secondDocument.<Map<String, Object>>read("$.data")).containsEntry("fileId", fileId)
                .containsEntry("chunkSizeCharacters", 80).containsEntry("chunkOverlapCharacters", 8);
        assertError(send(link), 409, 4004, "该文件已加入此知识库");

        assertThat(database.update("""
                UPDATE knowledge_document SET created_at = TIMESTAMPTZ '1899-01-01 00:00:00+00',
                    next_attempt_at = TIMESTAMPTZ '1899-01-01 00:00:00+00' WHERE file_id = ?
                """, UUID.fromString(fileId))).isEqualTo(2);
        runDocumentIndex(applicationContext);
        String firstQuery = documentQuery(firstKnowledgeBaseId, firstDocumentId);
        String secondQuery = documentQuery(secondKnowledgeBaseId, secondDocumentId);
        for (String query : List.of(firstQuery, secondQuery)) {
            var member = assertEnvelope(send(authenticatedRequest(DOCUMENTS + "/detail" + query, owner).GET().build()), 200, 200);
            assertThat(member.<String>read("$.data.status")).isEqualTo("READY");
            assertThat(getPage(DOCUMENTS + "/chunks" + query, owner, 1, 20, 1).<String>read("$.data.records[0].content"))
                    .contains("同一份原文件可以在两个知识库中独立索引");
        }

        var referenced = getFilePage(ACCOUNT_FILES + "?referenced=true", owner, 1, 20, 1);
        assertThat(referenced.<List<String>>read("$.data.records[*].id")).containsExactly(fileId);
        assertThat(referenced.<List<Object>>read("$.data.records[0].references")).containsExactlyInAnyOrder(
                Map.of("knowledgeBaseId", firstKnowledgeBaseId, "name", "首个引用库", "documentId", firstDocumentId, "status", "READY"),
                Map.of("knowledgeBaseId", secondKnowledgeBaseId, "name", "文档测试知识库", "documentId", secondDocumentId, "status", "READY"));
        assertThat(getFilePage(ACCOUNT_FILES + "?referenced=false", owner, 1, 20, 1).<List<String>>read("$.data.records[*].id"))
                .containsExactly(spareId);

        var renamed = assertEnvelope(send(applicationRequest("PUT", ACCOUNT_FILES, owner,
                Map.of("fileId", fileId, "fileName", "renamed-guide.txt"))), 200, 200);
        assertThat(renamed.<Map<String, Object>>read("$.data")).containsEntry("fileName", "renamed-guide.txt")
                .containsEntry("format", "TXT").containsEntry("referenceCount", 2);
        assertThat(OffsetDateTime.parse(renamed.<String>read("$.data.updatedAt")).toInstant())
                .isAfter(OffsetDateTime.parse(uploaded.<String>read("$.data.updatedAt")).toInstant());
        var renamedMember = assertEnvelope(send(authenticatedRequest(DOCUMENTS + "/detail" + secondQuery, owner).GET().build()), 200, 200);
        assertThat(renamedMember.<String>read("$.data.fileName")).isEqualTo("renamed-guide.txt");
        var binary = CLIENT.send(authenticatedRequest(downloadPath, owner).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(binary.statusCode()).isEqualTo(200);
        assertThat(binary.headers().firstValue("Content-Disposition"))
                .hasValueSatisfying(value -> assertThat(value).startsWith("attachment").contains("renamed-guide.txt"));
        assertThat(binary.body()).containsExactly(content);

        var deleteFile = authenticatedRequest(ACCOUNT_FILES + fileQuery, owner).DELETE().build();
        assertError(send(deleteFile), 409, 6002, "文件仍被知识库引用，请先移除引用");
        assertEnvelope(send(authenticatedRequest(DOCUMENTS + firstQuery, owner).DELETE().build()), 200, 200);
        assertError(send(deleteFile), 409, 6002, "文件仍被知识库引用，请先移除引用");
        assertEnvelope(send(authenticatedRequest(DOCUMENTS + secondQuery, owner).DELETE().build()), 200, 200);
        var unreferenced = assertEnvelope(send(authenticatedRequest(fileDetail, owner).GET().build()), 200, 200);
        assertThat(unreferenced.<Map<String, Object>>read("$.data")).containsEntry("referenceCount", 0)
                .containsEntry("references", List.of());
        assertThat(Files.readAllBytes(payload)).containsExactly(content);
        assertThat(assertEnvelope(send(deleteFile), 200, 200).<Object>read("$.data")).isNull();
        assertError(send(authenticatedRequest(fileDetail, owner).GET().build()), 404, 6001, "文件不存在");
        assertThat(payload).doesNotExist();
    }

    @Test
    void pagesDocumentChunksWithinTheOwningKnowledgeBase(@Autowired JdbcTemplate database,
                                                         @Autowired KnowledgeDocumentIndexRepository repository) throws Exception {
        String ownerToken = registerAndLogin("chunk_owner");
        String otherToken = registerAndLogin("chunk_other");
        String knowledgeBaseId = createDocumentKnowledgeBase(ownerToken);
        var upload = send(documentUpload(knowledgeBaseId, ownerToken, "chunks.md", "text/markdown", "# 切片示例".getBytes(UTF_8)));
        String documentId = assertEnvelope(upload, 201, 200, "文档上传成功").read("$.data.id");
        String chunks = DOCUMENTS + "/chunks" + documentQuery(knowledgeBaseId, documentId);

        assertError(send(request(chunks).GET().build()), 401, 1001, "请提供 Bearer 访问令牌");
        assertThat(getPage(chunks, ownerToken, 1, 20, 0).<List<Object>>read("$.data.records")).isEmpty();

        var profile = new EmbeddingProfile("test", "chunk-pagination-test", 3);
        var fixtures = List.of(
                new Chunk(0, "第一个切片", "概要 > 切片", new float[]{1, 0, 0}),
                new Chunk(1, "第二个切片", null, new float[]{0, 1, 0}),
                new Chunk(2, "第三个切片", null, new float[]{0, 0, 1}));
        publishTestChunks(database, repository, knowledgeBaseId, documentId, profile, fixtures);

        var defaultPage = getPage(chunks, ownerToken, 1, 20, 3);
        assertThat(defaultPage.<List<Integer>>read("$.data.records[*].chunkIndex")).containsExactly(0, 1, 2);
        assertThat(defaultPage.<Map<String, Object>>read("$.data.records[0]"))
                .containsOnlyKeys("id", "documentId", "chunkIndex", "content", "headingPath", "createdAt")
                .containsEntry("documentId", documentId)
                .containsEntry("chunkIndex", 0)
                .containsEntry("content", "第一个切片")
                .containsEntry("headingPath", "概要 > 切片");
        assertThat(defaultPage.<String>read("$.data.records[0].id")).isNotBlank();
        assertThat(defaultPage.<String>read("$.data.records[0].createdAt")).isNotBlank();
        assertThat(getPage(chunks + "&page=2&size=2", ownerToken, 2, 2, 3)
                .<List<Integer>>read("$.data.records[*].chunkIndex")).containsExactly(2);
        assertThat(getPage(chunks + "&page=3&size=2", ownerToken, 3, 2, 3)
                .<List<Object>>read("$.data.records")).isEmpty();
        assertInvalidPagination(chunks + "&page=1.5", ownerToken);
        assertInvalidPagination(chunks + "&size=0", ownerToken);

        assertError(send(authenticatedRequest(chunks, otherToken).GET().build()), 404, 3002, "知识库不存在");
        String otherKnowledgeBase = createDocumentKnowledgeBase(ownerToken);
        String wrongPath = DOCUMENTS + "/chunks" + documentQuery(otherKnowledgeBase, documentId);
        assertError(send(authenticatedRequest(wrongPath, ownerToken).GET().build()), 404, 4003, "文档不存在");
    }

    @Test
    void savesKnowledgeBaseDefaultsAndDocumentOverrides() throws Exception {
        String token = registerAndLogin("index_config_owner");
        var created = assertEnvelope(send(writeKnowledgeBase("POST", token,
                Map.of("name", "索引配置", "embeddingModel", "custom-model", "chunkSizeCharacters", 240))), 201, 200,
                "知识库创建成功");
        String knowledgeBaseId = created.read("$.data.id");
        assertThat(created.<Map<String, Object>>read("$.data"))
                .containsEntry("embeddingProvider", "ollama")
                .containsEntry("embeddingModel", "custom-model")
                .containsEntry("embeddingDimensions", 3)
                .containsEntry("chunkSizeCharacters", 240)
                .containsEntry("chunkOverlapCharacters", 70);

        byte[] content = "用于验证切片配置".getBytes(UTF_8);
        var inherited = assertEnvelope(send(documentUpload(knowledgeBaseId, token, "inherited.txt", "text/plain", content)),
                201, 200, "文档上传成功");
        assertThat(inherited.<Map<String, Object>>read("$.data"))
                .containsEntry("embeddingModel", "custom-model")
                .containsEntry("chunkSizeCharacters", 240)
                .containsEntry("chunkOverlapCharacters", 70);
        var overridden = assertEnvelope(send(documentUpload(knowledgeBaseId, token, "override.txt", "text/plain", content,
                80, 8)), 201, 200, "文档上传成功");
        assertThat(overridden.<Map<String, Object>>read("$.data"))
                .containsEntry("embeddingModel", "custom-model")
                .containsEntry("chunkSizeCharacters", 80)
                .containsEntry("chunkOverlapCharacters", 8);
        assertThat(assertEnvelope(send(documentUpload(knowledgeBaseId, token, "invalid.txt", "text/plain", content,
                80, 80)), 400, 1000).<Object>read("$.data")).isNull();
        assertThat(assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, token,
                Map.of("chunkSizeCharacters", 69))), 400, 1000).<Object>read("$.data")).isNull();

        var updated = assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, token,
                Map.of("embeddingModel", "updated-model", "chunkOverlapCharacters", 35))), 200, 200, "知识库修改成功");
        assertThat(updated.<Map<String, Object>>read("$.data"))
                .containsEntry("name", "索引配置")
                .containsEntry("embeddingModel", "updated-model")
                .containsEntry("chunkSizeCharacters", 240)
                .containsEntry("chunkOverlapCharacters", 35);
        String firstId = inherited.read("$.data.id");
        var previous = send(authenticatedRequest(DOCUMENTS + "/detail" + documentQuery(knowledgeBaseId, firstId),
                token).GET().build());
        assertThat(assertEnvelope(previous, 200, 200, "查询成功").<Map<String, Object>>read("$.data"))
                .containsEntry("embeddingModel", "custom-model")
                .containsEntry("chunkOverlapCharacters", 70);
        var later = assertEnvelope(send(documentUpload(knowledgeBaseId, token, "later.txt", "text/plain", content)),
                201, 200, "文档上传成功");
        assertThat(later.<Map<String, Object>>read("$.data"))
                .containsEntry("embeddingModel", "updated-model")
                .containsEntry("chunkSizeCharacters", 240)
                .containsEntry("chunkOverlapCharacters", 35);
    }

    @Test
    void searchesWithTheKnowledgeBaseProviderAndModel(@Autowired JdbcTemplate database,
                                                     @Autowired KnowledgeDocumentIndexRepository repository) throws Exception {
        String token = registerAndLogin("alternate_model_owner");
        var created = assertEnvelope(send(writeKnowledgeBase("POST", token,
                Map.of("name", "独立向量模型", "embeddingProvider", "openai-compatible",
                        "embeddingModel", ALTERNATE_MODEL, "embeddingDimensions", 2))), 201, 200, "知识库创建成功");
        String knowledgeBaseId = created.read("$.data.id");
        String documentId = uploadSearchDocument(knowledgeBaseId, token, "alternate.md");
        var profile = new EmbeddingProfile("openai-compatible", ALTERNATE_MODEL, 2);
        publishTestChunks(database, repository, knowledgeBaseId, documentId, profile, List.of(
                new Chunk(0, "无关切片", null, new float[]{1, 0}),
                new Chunk(1, "独立模型命中", null, new float[]{0, 1})));

        var response = search(knowledgeBaseId, token, "测试独立向量模型", 1);
        var hits = assertEnvelope(response, 200, 200, "检索成功");
        assertThat(hits.<List<String>>read("$.data.records[*].content")).containsExactly("独立模型命中");
        assertThat(hits.<List<String>>read("$.data.records[*].documentId")).containsExactly(documentId);
    }

    @Test
    void searchesMultipleKnowledgeBasesWithOneResultLimitAndChecksEveryGrant(@Autowired JdbcTemplate database,
                                                                             @Autowired KnowledgeDocumentIndexRepository repository) throws Exception {
        String token = registerAndLogin("multi_search_owner");
        String foreignToken = registerAndLogin("multi_search_other");
        String primaryLibrary = assertEnvelope(send(createKnowledgeBase(token, "日常维护")), 201, 200).read("$.data.id");
        String alternateLibrary = assertEnvelope(send(writeKnowledgeBase("POST", token,
                Map.of("name", "故障记录", "embeddingProvider", "openai-compatible", "embeddingModel", ALTERNATE_MODEL,
                        "embeddingDimensions", 2))), 201, 200).read("$.data.id");
        String foreignLibrary = createDocumentKnowledgeBase(foreignToken);
        String primaryDocument = uploadSearchDocument(primaryLibrary, token, "maintenance.md");
        String alternateDocument = uploadSearchDocument(alternateLibrary, token, "issue.md");
        String question = "量产报警记录";
        publishTestChunks(database, repository, primaryLibrary, primaryDocument, new EmbeddingProfile("ollama", SEARCH_MODEL, 3),
                List.of(new Chunk(0, "例行设备巡检", "维护计划", new float[]{0, 1, 0})));
        publishTestChunks(database, repository, alternateLibrary, alternateDocument,
                new EmbeddingProfile("openai-compatible", ALTERNATE_MODEL, 2),
                List.of(new Chunk(0, "量产报警记录和故障处理方法。", question, new float[]{0, 1})));

        var scope = List.of(primaryLibrary, alternateLibrary);
        var top = assertEnvelope(multiSearch(token, scope, question, 1), 200, 200, "检索成功");
        assertThat(top.<List<String>>read("$.data.records[*].knowledgeBaseId")).containsExactly(alternateLibrary);
        assertThat(top.<String>read("$.data.records[0].knowledgeBaseName")).isEqualTo("故障记录");
        assertThat(top.<String>read("$.data.records[0].documentId")).isEqualTo(alternateDocument);
        var both = assertEnvelope(multiSearch(token, scope, question, 2), 200, 200, "检索成功");
        assertThat(both.<List<String>>read("$.data.records[*].knowledgeBaseId")).containsExactly(alternateLibrary, primaryLibrary);
        assertThat(both.<List<String>>read("$.data.records[*].knowledgeBaseName")).containsExactly("故障记录", "日常维护");
        assertThat(assertEnvelope(search(primaryLibrary, token, question, 1), 200, 200)
                .<List<String>>read("$.data.records[*].documentId")).containsExactly(primaryDocument);
        assertError(multiSearch(token, List.of(primaryLibrary, foreignLibrary), question, 2), 404, 3002, "知识库不存在");
        assertError(multiSearch(token, List.of(), question, 1), 400, 1000,
                "检索须提供非空 knowledgeBaseIds，或单独提供 knowledgeBaseId");

        var restricted = issueOpenCredentials(token, "只能检索维护库", List.of(primaryLibrary));
        var fullyGranted = issueOpenCredentials(token, "可检索两个库", scope);
        var openInput = Map.of("knowledgeBaseIds", scope, "question", question, "topK", 1);
        assertError(openWrite(restricted, "POST", OPEN_SEARCH, openInput), 404, 3002, "知识库不存在");
        var openHit = assertEnvelope(openWrite(fullyGranted, "POST", OPEN_SEARCH, openInput), 200, 200);
        assertThat(openHit.<List<String>>read("$.data.records[*].knowledgeBaseId")).containsExactly(alternateLibrary);
        assertThat(openHit.<String>read("$.data.records[0].knowledgeBaseName")).isEqualTo("故障记录");
        assertEnvelope(send(updateKnowledgeBase(alternateLibrary, token, Map.of("enabled", false))), 200, 200);
        assertError(openWrite(fullyGranted, "POST", OPEN_SEARCH, openInput), 404, 3002, "知识库不存在");
        assertThat(assertEnvelope(multiSearch(token, scope, question, 1), 200, 200)
                .<List<String>>read("$.data.records[*].knowledgeBaseId")).containsExactly(alternateLibrary);

        var summaries = getPage(KNOWLEDGE_BASES, token, 1, 20, 2);
        var records = summaries.<List<Map<String, Object>>>read("$.data.records");
        assertThat(records).filteredOn(record -> primaryLibrary.equals(record.get("id"))).singleElement().satisfies(record -> {
            assertThat(record).containsEntry("documentCount", 1);
            assertThat(JsonPath.parse(record).<List<String>>read("$.applications[*].name"))
                    .containsExactlyInAnyOrder("只能检索维护库", "可检索两个库");
        });
    }

    @Test
    void ranksTheMatchingStabilityHeadingAboveHigherCosineDistractors(@Autowired JdbcTemplate database,
                                                                      @Autowired KnowledgeDocumentIndexRepository repository)
            throws Exception {
        String token = registerAndLogin("heading_search_owner");
        String otherToken = registerAndLogin("heading_search_other");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String otherKnowledgeBaseId = createDocumentKnowledgeBase(otherToken);
        String question = "PVE 安装 fnOS 稳定性如何？";
        String targetHeading = "一、" + question;
        String targetContent = "长期运行表现平稳，升级前仍建议完整备份。";
        String targetFileName = "fnos-stability.md";
        var profile = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);

        String targetDocument = uploadSearchDocument(knowledgeBaseId, token, targetFileName);
        publishTestChunks(database, repository, knowledgeBaseId, targetDocument, profile,
                List.of(new Chunk(0, targetContent, targetHeading, new float[]{0, 1, 0})));
        String setupDocument = uploadSearchDocument(knowledgeBaseId, token, "fnos-setup.md");
        publishTestChunks(database, repository, knowledgeBaseId, setupDocument, profile, List.of(
                new Chunk(0, "在 PVE 新建虚拟机并加载 fnOS 安装镜像。", "二、PVE 安装 fnOS 的步骤", new float[]{1, 0, 0}),
                new Chunk(1, "将核显直通给 fnOS，启用视频硬解。", "三、PVE 核显直通与硬解", new float[]{1, 0, 0})));
        String otherDocument = uploadSearchDocument(otherKnowledgeBaseId, otherToken, "other-stability.md");
        publishTestChunks(database, repository, otherKnowledgeBaseId, otherDocument, profile,
                List.of(new Chunk(0, "另一个账号的 PVE 稳定性记录。", targetHeading, new float[]{1, 0, 0})));

        var result = assertEnvelope(search(knowledgeBaseId, token, question, 1), 200, 200, "检索成功");
        assertThat(result.<List<Object>>read("$.data.records")).hasSize(1);
        assertThat(result.<Map<String, Object>>read("$.data.records[0]"))
                .containsEntry("documentId", targetDocument)
                .containsEntry("fileName", targetFileName)
                .containsEntry("headingPath", targetHeading)
                .containsEntry("content", targetContent)
                .containsEntry("chunkIndex", 0);
        assertThat(result.<Number>read("$.data.records[0].similarity").doubleValue()).isCloseTo(0.0, within(1e-6));
        assertError(search(knowledgeBaseId, otherToken, question, 1), 404, 3002, "知识库不存在");
    }

    @Test
    void blendsMatchesUsingTheQueryEncodingForEachIndexVersion(@Autowired JdbcTemplate database,
                                                               @Autowired KnowledgeDocumentIndexRepository repository)
            throws Exception {
        String token = registerAndLogin("mixed_input_search_owner");
        var profile = new EmbeddingProfile("ollama", "nomic-embed-text", 3);
        var created = assertEnvelope(send(writeKnowledgeBase("POST", token,
                Map.of("name", "混合文档索引", "embeddingModel", profile.model(), "embeddingDimensions", profile.dimensions()))),
                201, 200, "知识库创建成功");
        String knowledgeBaseId = created.read("$.data.id");

        String legacyDocument = uploadSearchDocument(knowledgeBaseId, token, "legacy-input.md");
        publishTestChunks(database, repository, knowledgeBaseId, legacyDocument, profile, 1, List.of(
                new Chunk(0, "圆形候选", null, new float[]{1, 0, 0}),
                new Chunk(1, "木纹材料", null, new float[]{0, 1, 0})));
        String currentDocument = uploadSearchDocument(knowledgeBaseId, token, "current-input.md");
        publishTestChunks(database, repository, knowledgeBaseId, currentDocument, profile, 2, List.of(
                new Chunk(0, "方形候选", null, new float[]{0, 1, 0}),
                new Chunk(1, "山路线索", null, new float[]{1, 0, 0})));

        var result = assertEnvelope(search(knowledgeBaseId, token, MIXED_VERSION_QUESTION, 2), 200, 200, "检索成功");
        assertThat(result.<List<String>>read("$.data.records[*].content")).containsExactlyInAnyOrder("圆形候选", "方形候选");
        assertThat(result.<List<String>>read("$.data.records[*].documentId"))
                .containsExactlyInAnyOrder(legacyDocument, currentDocument);
        assertThat(result.<List<Number>>read("$.data.records[*].similarity"))
                .allSatisfy(similarity -> assertThat(similarity.doubleValue()).isCloseTo(1.0, within(1e-6)));
    }

    @Test
    void fillsTopKWithIndependentEvidenceAfterSuppressingOverlappingChunks(@Autowired JdbcTemplate database,
                                                                           @Autowired KnowledgeDocumentIndexRepository repository)
            throws Exception {
        String token = registerAndLogin("deduplicated_search_owner");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String mainDocument = uploadSearchDocument(knowledgeBaseId, token, "maintenance.md");
        String otherDocument = uploadSearchDocument(knowledgeBaseId, token, "independent-source.md");
        var profile = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);
        String repeated = "部署前核对设备编号并备份配置。升级完成后核验 系统日志、交换机端口与存储状态，记录结果并归档。";
        String independent = "维护窗口过后进行用户验收并记录工单号。";
        publishTestChunks(database, repository, knowledgeBaseId, mainDocument, profile, List.of(
                new Chunk(0, repeated, "运行记录", new float[]{1, 0, 0}),
                new Chunk(1, repeated + "附注", "运行记录", new float[]{1, 0.05f, 0}),
                new Chunk(2, repeated.replace(" ", "\n\t"), "运行记录", new float[]{1, 0.1f, 0}),
                new Chunk(3, repeated, "验收附录", new float[]{1, 0.15f, 0}),
                new Chunk(4, independent, "运行记录", new float[]{1, 0.6f, 0})));
        publishTestChunks(database, repository, knowledgeBaseId, otherDocument, profile,
                List.of(new Chunk(0, repeated, "运行记录", new float[]{1, 0.5f, 0})));

        var hits = assertEnvelope(search(knowledgeBaseId, token, "retrieval regression test", 4), 200, 200, "检索成功");

        assertThat(hits.<List<Integer>>read("$.data.records[*].chunkIndex")).containsExactly(0, 3, 0, 4);
        assertThat(hits.<List<String>>read("$.data.records[*].documentId"))
                .containsExactly(mainDocument, mainDocument, otherDocument, mainDocument);
        assertThat(hits.<List<String>>read("$.data.records[*].headingPath"))
                .containsExactly("运行记录", "验收附录", "运行记录", "运行记录");
        assertThat(hits.<String>read("$.data.records[3].content")).isEqualTo(independent);
    }

    @Test
    void promotesMatchingTechnicalTermsAcrossHeadingAndBody(@Autowired JdbcTemplate database,
                                                            @Autowired KnowledgeDocumentIndexRepository repository)
            throws Exception {
        String token = registerAndLogin("technical_search_owner");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String documentId = uploadSearchDocument(knowledgeBaseId, token, "device-passthrough.md");
        var profile = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);
        String heading = "VFIO-PCI 驱动配置";
        String content = "设备绑定前确认 IOMMU 分组。";
        publishTestChunks(database, repository, knowledgeBaseId, documentId, profile, List.of(
                new Chunk(0, "检查电源和硬盘健康状态。", "节点维护", new float[]{1, 0, 0}),
                new Chunk(1, "设备绑定后确认操作日志。", "日常检查", new float[]{1, 0.25f, 0}),
                new Chunk(2, content, heading, new float[]{1, 1, 0})));

        var hits = assertEnvelope(search(knowledgeBaseId, token, "vfio-pci 绑定", 1), 200, 200, "检索成功");

        assertThat(hits.<List<Object>>read("$.data.records")).hasSize(1);
        assertThat(hits.<Map<String, Object>>read("$.data.records[0]"))
                .containsEntry("documentId", documentId)
                .containsEntry("headingPath", heading)
                .containsEntry("content", content)
                .containsEntry("chunkIndex", 2);
        assertThat(hits.<Number>read("$.data.records[0].similarity").doubleValue())
                .isCloseTo(1 / Math.sqrt(2), within(1e-6));
    }

    @Test
    void retrievesBodyKeywordsOutsideTheVectorCandidateWindow(@Autowired JdbcTemplate database,
                                                               @Autowired KnowledgeDocumentIndexRepository repository)
            throws Exception {
        String token = registerAndLogin("body_keyword_search_owner");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String documentId = uploadSearchDocument(knowledgeBaseId, token, "driver-notes.md");
        var profile = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);

        // 让高余弦结果填满向量召回窗口，目标只有经正文关键词召回才能进入重排。
        var chunks = new ArrayList<Chunk>();
        chunks.add(new Chunk(0, "旧驱动记录只涉及 xi915、i9150 和 vfio-pci2。", "操作备忘", new float[]{1, 0, 0}));
        for (int index = 1; index < 32; index++) {
            chunks.add(new Chunk(index, "第 " + index + " 条记录：检查机柜温度与机房电源。",
                    "操作备忘", new float[]{1, 0, 0}));
        }
        int targetIndex = chunks.size();
        String target = "配置核显直通时先加载 vfio-pci，再安装 i915-sriov-dkms 驱动。";
        chunks.add(new Chunk(targetIndex, target, "驱动说明", new float[]{0, 1, 0}));
        publishTestChunks(database, repository, knowledgeBaseId, documentId, profile, chunks);

        for (String question : List.of("核显直通 ＶＦＩＯ－ＰＣＩ i915", "i915", "核显直通", "vfio-pci")) {
            var hits = assertEnvelope(search(knowledgeBaseId, token, question, 1), 200, 200, "检索成功");
            assertThat(hits.<List<Object>>read("$.data.records")).as("检索问题：%s", question).hasSize(1);
            assertThat(hits.<Map<String, Object>>read("$.data.records[0]")).as("检索问题：%s", question)
                    .containsEntry("documentId", documentId)
                    .containsEntry("chunkIndex", targetIndex)
                    .containsEntry("content", target);
            assertThat(hits.<Number>read("$.data.records[0].similarity").doubleValue())
                    .isCloseTo(0.0, within(1e-6));
        }
    }

    @Test
    void searchesOnlyReadyCompatibleChunksInTheOwningKnowledgeBase(@Autowired JdbcTemplate database,
                                                                  @Autowired KnowledgeDocumentIndexRepository repository)
            throws Exception {
        String token = registerAndLogin("search_owner");
        String otherToken = registerAndLogin("search_other");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String question = "向量验收问题";
        assertError(search(knowledgeBaseId, null, question, null), 401, 1001, "请提供 Bearer 访问令牌");
        assertError(search(knowledgeBaseId, otherToken, question, null), 404, 3002, "知识库不存在");
        assertError(search(null, token, question, null), 400, 1000, "知识库标识不能为空");
        assertError(search("invalid-id", token, question, null), 400, 1000, "知识库标识格式无效");
        assertThat(assertEnvelope(search(knowledgeBaseId, token, " ", null), 400, 1000).<Object>read("$.data")).isNull();
        assertThat(assertEnvelope(search(knowledgeBaseId, token, "问".repeat(1201), null), 400, 1000)
                .<Object>read("$.data")).isNull();
        for (int invalidTopK : List.of(0, 21)) {
            assertThat(assertEnvelope(search(knowledgeBaseId, token, question, invalidTopK), 400, 1000)
                    .<Object>read("$.data")).isNull();
        }

        String earlierModelDocument = uploadSearchDocument(knowledgeBaseId, token, "old-model.md");
        var pending = search(knowledgeBaseId, token, EMBEDDING_FAILURE_QUESTION, null);
        assertThat(assertEnvelope(pending, 200, 200, "检索成功").<List<Object>>read("$.data.records")).isEmpty();

        var excluded = List.of(new Chunk(0, "不应命中的切片", null, new float[]{1, 0, 0}));
        publishTestChunks(database, repository, knowledgeBaseId, earlierModelDocument,
                new EmbeddingProfile("ollama", "old-model", 3), excluded);
        assertThat(assertEnvelope(search(knowledgeBaseId, token, question, null), 409, 1007)
                .<Object>read("$.data")).isNull();

        String wrongProvider = uploadSearchDocument(knowledgeBaseId, token, "wrong-provider.md");
        publishTestChunks(database, repository, knowledgeBaseId, wrongProvider,
                new EmbeddingProfile("openai-compatible", SEARCH_MODEL, 3), excluded);
        String wrongDimensions = uploadSearchDocument(knowledgeBaseId, token, "wrong-dimensions.md");
        publishTestChunks(database, repository, knowledgeBaseId, wrongDimensions,
                new EmbeddingProfile("ollama", SEARCH_MODEL, 2),
                List.of(new Chunk(0, "不同维度的切片", null, new float[]{1, 0})));

        var compatible = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);
        String otherKnowledgeBase = createDocumentKnowledgeBase(token);
        String otherDocument = uploadSearchDocument(otherKnowledgeBase, token, "other-knowledge-base.md");
        publishTestChunks(database, repository, otherKnowledgeBase, otherDocument, compatible, excluded);

        String matchingDocument = uploadSearchDocument(knowledgeBaseId, token, "matching.md");
        var searchable = List.of(
                new Chunk(0, "正交", null, new float[]{0, 1, 0}),
                new Chunk(1, "反向", null, new float[]{-1, 0, 0}),
                new Chunk(2, "完全匹配", "说明 > 检索", new float[]{1, 0, 0}),
                new Chunk(3, "低相关", null, new float[]{-1, 1, 0}),
                new Chunk(4, "高相关", null, new float[]{1, 1, 0}),
                new Chunk(5, "部分相关", null, new float[]{1, 2, 0}));
        publishTestChunks(database, repository, knowledgeBaseId, matchingDocument, compatible, searchable);

        var defaults = assertEnvelope(search(knowledgeBaseId, token, question, null), 200, 200, "检索成功");
        assertThat(defaults.<List<String>>read("$.data.records[*].content"))
                .containsExactly("完全匹配", "高相关", "部分相关", "正交", "低相关");
        assertThat(defaults.<Map<String, Object>>read("$.data.records[0]"))
                .containsOnlyKeys("chunkId", "content", "similarity", "chunkIndex", "headingPath", "documentId", "fileName",
                        "knowledgeBaseId", "knowledgeBaseName")
                .containsEntry("knowledgeBaseId", knowledgeBaseId)
                .containsEntry("knowledgeBaseName", "文档测试知识库")
                .containsEntry("chunkIndex", 2).containsEntry("headingPath", "说明 > 检索")
                .containsEntry("documentId", matchingDocument).containsEntry("fileName", "matching.md");
        assertThat(defaults.<String>read("$.data.records[0].chunkId")).isNotBlank();
        assertThat(defaults.<Number>read("$.data.records[0].similarity").doubleValue()).isCloseTo(1.0, within(1e-6));
        assertThat(defaults.<Number>read("$.data.records[1].similarity").doubleValue())
                .isCloseTo(1 / Math.sqrt(2), within(1e-6));

        var limited = assertEnvelope(search(knowledgeBaseId, token, question, 2), 200, 200, "检索成功");
        assertThat(limited.<List<String>>read("$.data.records[*].content")).containsExactly("完全匹配", "高相关");
        var atLimits = assertEnvelope(search(knowledgeBaseId, token, "问".repeat(1200), 20), 200, 200, "检索成功");
        assertThat(atLimits.<List<String>>read("$.data.records[*].content"))
                .containsExactly("完全匹配", "高相关", "部分相关", "正交", "低相关", "反向");
        assertThat(assertEnvelope(search(knowledgeBaseId, token, EMBEDDING_FAILURE_QUESTION, null), 503, 1098)
                .<Object>read("$.data")).isNull();
    }

    @Test
    void reportsSearchPerformanceByAccountScopeAndSource(@Autowired JdbcTemplate database,
                                                         @Autowired KnowledgeDocumentIndexRepository repository,
                                                         @Autowired KnowledgeSearchMetricsRecorder recorder) throws Exception {
        String token = registerAndLogin("search_metrics_owner");
        String otherToken = registerAndLogin("search_metrics_other");
        String library = createDocumentKnowledgeBase(token);
        String emptyLibrary = createDocumentKnowledgeBase(token);
        var app = issueOpenCredentials(token, "检索指标应用", List.of(library));
        String id = uploadSearchDocument(library, token, "metrics.md");
        publishTestChunks(database, repository, library, id, new EmbeddingProfile("ollama", SEARCH_MODEL, 3),
                List.of(new Chunk(0, "检索指标测试切片", null, new float[]{1, 0, 0})));

        String question = "检索指标统计";
        assertEnvelope(search(library, token, question, null), 200, 200);
        assertEnvelope(openWrite(app, "POST", OPEN_SEARCH, Map.of("knowledgeBaseId", library, "question", question)), 200, 200);
        assertThat(assertEnvelope(search(emptyLibrary, token, question, null), 200, 200)
                .<List<Object>>read("$.data.records")).isEmpty();
        assertEnvelope(search(library, token, EMBEDDING_FAILURE_QUESTION, null), 503, 1098);
        assertEnvelope(multiSearch(token, List.of(library, emptyLibrary), question, 5), 200, 200);
        assertEnvelope(search(library, token, "", null), 400, 1000);
        assertEnvelope(search(library, otherToken, question, null), 404, 3002);
        recorder.flush();

        String metrics = SEARCH + "/metrics";
        var all = assertEnvelope(send(authenticatedRequest(metrics, token).GET().build()), 200, 200);
        assertThat(all.<Map<String, Object>>read("$.data.summary"))
                .containsEntry("requests", 5).containsEntry("succeeded", 4).containsEntry("matched", 3)
                .containsEntry("matchRate", 0.75).containsEntry("cacheHits", 1).containsEntry("cacheLookups", 5)
                .containsEntry("cacheUseRate", 0.2).containsEntry("cacheErrors", 0)
                .containsEntry("recallRequests", 4).containsEntry("successfulRecalls", 3)
                .containsEntry("recallSuccessRate", 0.75);
        assertThat(all.<Number>read("$.data.summary.latencyP50Ms").longValue())
                .isBetween(0L, all.<Number>read("$.data.summary.latencyP95Ms").longValue());
        assertThat(all.<List<Number>>read("$.data.trend[*].metrics.requests").stream().mapToLong(Number::longValue).sum())
                .isEqualTo(5);

        var single = assertEnvelope(send(authenticatedRequest(metrics + knowledgeBaseQuery(library), token).GET().build()), 200, 200);
        assertThat(single.<Number>read("$.data.summary.requests").intValue()).isEqualTo(3);
        var multi = assertEnvelope(send(authenticatedRequest(metrics + "?multiOnly=true&range=7d", token).GET().build()), 200, 200);
        assertThat(multi.<Number>read("$.data.summary.requests").intValue()).isEqualTo(1);
        assertThat(multi.<String>read("$.data.interval")).isEqualTo("day");
        var appOnly = assertEnvelope(send(authenticatedRequest(metrics + "?source=OPEN_API", token).GET().build()), 200, 200);
        assertThat(appOnly.<Map<String, Object>>read("$.data.summary"))
                .containsEntry("requests", 1).containsEntry("cacheUseRate", 1.0).containsEntry("recallSuccessRate", null);
        var other = assertEnvelope(send(authenticatedRequest(metrics, otherToken).GET().build()), 200, 200);
        assertThat(other.<Map<String, Object>>read("$.data.summary"))
                .containsEntry("requests", 0).containsEntry("matchRate", null).containsEntry("latencyP95Ms", null);
        assertEnvelope(send(authenticatedRequest(metrics + knowledgeBaseQuery(library), otherToken).GET().build()), 404, 3002);
        assertEnvelope(send(authenticatedRequest(metrics + "?range=1h", token).GET().build()), 400, 1000);
    }

    @Test
    void cachesSearchResultsUntilTheKnowledgeChanges(@Autowired JdbcTemplate database,
                                                    @Autowired KnowledgeDocumentIndexRepository repository,
                                                    @Autowired StringRedisTemplate redis) throws Exception {
        String token = registerAndLogin("search_cache_owner");
        String otherToken = registerAndLogin("search_cache_other");
        String library = createDocumentKnowledgeBase(token);
        String secondLibrary = createDocumentKnowledgeBase(token);
        var app = issueOpenCredentials(token, "缓存测试应用", List.of(library));
        var uploaded = assertEnvelope(send(documentUpload(library, token, "before.md", "text/markdown", "原文件内容".getBytes(UTF_8))),
                201, 200);
        String documentId = uploaded.read("$.data.id");
        String fileId = uploaded.read("$.data.fileId");
        var profile = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);
        publishTestChunks(database, repository, library, documentId, profile,
                List.of(new Chunk(0, "原索引切片", null, new float[]{1, 0, 0})));

        var existingKeys = redis.keys(SEARCH_CACHE_PREFIX + "*");
        var query = Map.of("knowledgeBaseId", library, "question", SEARCH_CACHE_QUESTION);
        var original = assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, null), 200, 200);
        int loaded = SEARCH_CACHE_EMBEDDINGS.get();
        assertThat(loaded).isPositive();
        assertThat(original.<String>read("$.data.records[0].fileName")).isEqualTo("before.md");
        assertThat(assertEnvelope(search(library, token, " " + SEARCH_CACHE_QUESTION + " ", 5), 200, 200).jsonString())
                .isEqualTo(original.jsonString());
        assertThat(assertEnvelope(openWrite(app, "POST", OPEN_SEARCH, query), 200, 200).jsonString())
                .isEqualTo(original.jsonString());
        assertError(search(library, otherToken, SEARCH_CACHE_QUESTION, null), 404, 3002, "知识库不存在");
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded);
        assertThat(redis.keys(SEARCH_CACHE_PREFIX + "*").stream().filter(key -> !existingKeys.contains(key)).toList())
                .singleElement().satisfies(key -> assertThat(redis.getExpire(key)).isBetween(1L, 300L));

        assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, 1), 200, 200);
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded + 1);
        var combined = assertEnvelope(multiSearch(token, List.of(library, secondLibrary), SEARCH_CACHE_QUESTION, 5), 200, 200);
        assertThat(assertEnvelope(multiSearch(token, List.of(secondLibrary, library), SEARCH_CACHE_QUESTION, 5), 200, 200)
                .jsonString()).isEqualTo(combined.jsonString());
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded + 2);

        assertEnvelope(send(applicationRequest("PUT", ACCOUNT_FILES, token, Map.of("fileId", fileId, "fileName", "after.md"))),
                200, 200);
        var renamed = assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, null), 200, 200);
        assertThat(renamed.<String>read("$.data.records[0].fileName")).isEqualTo("after.md");
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded + 3);

        assertEnvelope(send(applicationRequest("POST", DOCUMENTS + "/reindex", token,
                Map.of("knowledgeBaseId", library, "documentId", documentId))), 202, 200);
        assertThat(assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, null), 200, 200).jsonString())
                .isEqualTo(renamed.jsonString());
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded + 3);
        publishTestChunks(database, repository, library, documentId, profile,
                List.of(new Chunk(0, "最新索引切片", null, new float[]{1, 0, 0})));
        var published = assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, null), 200, 200);
        assertThat(published.<String>read("$.data.records[0].content")).isEqualTo("最新索引切片");
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded + 4);

        assertEnvelope(send(updateKnowledgeBase(library, token, Map.of("enabled", false, "name", "已关闭缓存测试库"))), 200, 200);
        assertError(openWrite(app, "POST", OPEN_SEARCH, query), 404, 3002, "知识库不存在");
        var changed = assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, null), 200, 200);
        assertThat(changed.<String>read("$.data.records[0].knowledgeBaseName")).isEqualTo("已关闭缓存测试库");
        assertThat(SEARCH_CACHE_EMBEDDINGS).hasValue(loaded + 5);
        assertEnvelope(send(authenticatedRequest(DOCUMENTS + documentQuery(library, documentId), token).DELETE().build()), 200, 200);
        assertThat(assertEnvelope(search(library, token, SEARCH_CACHE_QUESTION, null), 200, 200)
                .<List<Object>>read("$.data.records")).isEmpty();
    }

    @Test
    void rebuildsAndRetriesADocumentWhileServingItsPublishedChunks(@Autowired JdbcTemplate database,
                                                                  @Autowired KnowledgeDocumentIndexRepository repository,
                                                                  @Autowired ApplicationContext context) throws Exception {
        String token = registerAndLogin("document_reindex_owner");
        String otherToken = registerAndLogin("document_reindex_other");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String documentId = uploadSearchDocument(knowledgeBaseId, token, "reindex.md");
        String reindexPath = DOCUMENTS + "/reindex";
        String openReindexPath = OPEN_DOCUMENTS + "/reindex";
        var body = Map.of("knowledgeBaseId", knowledgeBaseId, "documentId", documentId);
        var reindex = applicationRequest("POST", reindexPath, token, body);
        String query = "?knowledgeBaseId=" + knowledgeBaseId + "&documentId=" + documentId;
        var chunks = authenticatedRequest(DOCUMENTS + "/chunks" + query, token).GET().build();
        var detail = authenticatedRequest(DOCUMENTS + "/detail" + query, token).GET().build();
        var app = issueOpenCredentials(token, "重建索引应用", List.of(knowledgeBaseId));
        var openDetail = openRequest(app, OPEN_DOCUMENTS + "/detail" + query).GET().build();
        var ungranted = issueOpenCredentials(token, "未授权应用", List.of());

        assertError(send(applicationRequest("POST", reindexPath, token, Map.of("knowledgeBaseId", knowledgeBaseId))),
                400, 1000, "文档标识不能为空");
        assertError(send(applicationRequest("POST", reindexPath, otherToken, body)), 404, 3002, "知识库不存在");
        assertError(openWrite(ungranted, "POST", openReindexPath, body), 404, 3002, "知识库不存在");
        assertEnvelope(send(reindex), 409, 4005);

        var profile = new EmbeddingProfile("ollama", SEARCH_MODEL, 3);
        publishTestChunks(database, repository, knowledgeBaseId, documentId, profile,
                List.of(new Chunk(0, "上一次发布的切片", null, new float[]{1, 0, 0})));
        String oldChunkId = assertEnvelope(send(chunks), 200, 200).read("$.data.records[0].id");
        String oldIndexTime = assertEnvelope(send(detail), 200, 200).read("$.data.indexedAt");

        var first = CLIENT.sendAsync(reindex, HttpResponse.BodyHandlers.ofString());
        var second = CLIENT.sendAsync(reindex, HttpResponse.BodyHandlers.ofString());
        var responses = List.of(first.get(), second.get());
        assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(202, 409);
        var queued = assertEnvelope(responses.stream().filter(response -> response.statusCode() == 202).findFirst().orElseThrow(),
                202, 200, "索引任务已提交");
        assertThat(queued.<Map<String, Object>>read("$.data"))
                .containsEntry("status", "PENDING").containsEntry("indexAttempts", 0)
                .containsEntry("indexedAt", oldIndexTime).containsEntry("chunkCount", 1);
        assertThat(queued.<Map<String, Object>>read("$.data.indexProgress"))
                .containsEntry("stage", "QUEUED").containsEntry("processedChunks", 0).containsEntry("totalChunks", null);
        assertThat(assertEnvelope(search(knowledgeBaseId, token, "上一次发布的切片", 1), 200, 200)
                .<String>read("$.data.records[0].chunkId")).isEqualTo(oldChunkId);

        UUID documentUuid = UUID.fromString(documentId);
        database.update("UPDATE knowledge_document SET created_at = '1900-01-01 00:00:00+00' WHERE id = ?", documentUuid);
        Instant now = Instant.now();
        Claim claim = repository.claimNext(now, Duration.ofMinutes(1), 3).orElseThrow();
        assertThat(claim.documentId()).isEqualTo(documentUuid);
        var parsing = assertEnvelope(send(detail), 200, 200);
        assertThat(parsing.<String>read("$.data.status")).isEqualTo("PROCESSING");
        assertThat(parsing.<String>read("$.data.indexProgress.stage")).isEqualTo("PARSING");
        assertThat(repository.advanceProgress(claim, KnowledgeIndexStage.EMBEDDING, 2, 5, now, Duration.ofMinutes(1))).isTrue();
        var indexProgress = assertEnvelope(send(detail), 200, 200).<Map<String, Object>>read("$.data.indexProgress");
        assertThat(indexProgress).containsEntry("stage", "EMBEDDING").containsEntry("processedChunks", 2)
                .containsEntry("totalChunks", 5).containsKey("updatedAt");
        assertThat(assertEnvelope(send(openDetail), 200, 200).<Map<String, Object>>read("$.data.indexProgress"))
                .isEqualTo(indexProgress);
        assertThat(assertEnvelope(send(chunks), 200, 200).<String>read("$.data.records[0].id")).isEqualTo(oldChunkId);

        assertThat(repository.fail(claim, "索引重建测试失败", false, now, now, 3)).isTrue();
        var failed = assertEnvelope(send(detail), 200, 200);
        assertThat(failed.<Map<String, Object>>read("$.data"))
                .containsEntry("status", "FAILED").containsEntry("indexError", "索引重建测试失败")
                .containsEntry("indexAttempts", 1).containsEntry("indexedAt", oldIndexTime);
        assertThat(failed.<Map<String, Object>>read("$.data.indexProgress"))
                .containsEntry("stage", "FAILED").containsEntry("processedChunks", 2).containsEntry("totalChunks", 5);
        assertThat(assertEnvelope(search(knowledgeBaseId, token, "上一次发布的切片", 1), 200, 200)
                .<String>read("$.data.records[0].chunkId")).isEqualTo(oldChunkId);

        assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, token, Map.of("enabled", false))), 200, 200);
        assertError(openWrite(app, "POST", openReindexPath, body), 404, 3002, "知识库不存在");
        assertEnvelope(send(updateKnowledgeBase(knowledgeBaseId, token, Map.of("enabled", true))), 200, 200);
        var retried = assertEnvelope(openWrite(app, "POST", openReindexPath, body), 202, 200);
        assertThat(retried.<Map<String, Object>>read("$.data"))
                .containsEntry("status", "PENDING").containsEntry("indexAttempts", 0).containsEntry("indexError", null);
        assertThat(retried.<Map<String, Object>>read("$.data.indexProgress"))
                .containsEntry("stage", "QUEUED").containsEntry("processedChunks", 0).containsEntry("totalChunks", null);

        runDocumentIndex(context);
        var complete = assertEnvelope(send(detail), 200, 200);
        assertThat(complete.<Map<String, Object>>read("$.data"))
                .containsEntry("status", "READY").containsEntry("indexAttempts", 1).containsEntry("indexError", null)
                .doesNotContainEntry("indexedAt", oldIndexTime);
        assertThat(complete.<Map<String, Object>>read("$.data.indexProgress"))
                .containsEntry("stage", "COMPLETED").containsEntry("processedChunks", 1).containsEntry("totalChunks", 1);
        assertThat(assertEnvelope(send(chunks), 200, 200).<String>read("$.data.records[0].id")).isNotEqualTo(oldChunkId);
    }

    @Test
    @Transactional
    void rejectsIndexWritebackFromAnExpiredClaim(@Autowired JdbcTemplate database,
                                                  @Autowired KnowledgeDocumentIndexRepository repository) {
        UUID accountId = database.queryForObject("""
                INSERT INTO account (username, password_hash) VALUES ('expired_index_claim', 'unused') RETURNING id
                """, UUID.class);
        UUID knowledgeBaseId = database.queryForObject("""
                INSERT INTO knowledge_base (owner_account_id, name) VALUES (?, '租约验证') RETURNING id
                """, UUID.class, accountId);
        UUID fileId = database.queryForObject("""
                INSERT INTO knowledge_file (owner_account_id, file_name, format, size_bytes)
                VALUES (?, 'lease.txt', 'TXT', 3) RETURNING id
                """, UUID.class, accountId);
        Instant now = Instant.now();
        UUID previousClaimId = UUID.randomUUID();
        UUID documentId = database.queryForObject("""
                INSERT INTO knowledge_document (knowledge_base_id, file_id, file_name, format, size_bytes,
                                                status, attempt_count, claim_id, lease_until, created_at)
                VALUES (?, ?, 'lease.txt', 'TXT', 3, 'PROCESSING', 1, ?, ?, '2000-01-01 00:00:00+00') RETURNING id
                """, UUID.class, knowledgeBaseId, fileId, previousClaimId, now.minusSeconds(1).atOffset(ZoneOffset.UTC));

        Claim expired = new Claim(documentId, knowledgeBaseId, "TXT", previousClaimId, 1);
        Claim active = repository.claimNext(now, Duration.ofMinutes(1), 3).orElseThrow();
        var profile = new EmbeddingProfile("test", "lease-test", 3);
        var chunks = List.of(new Chunk(0, "测试切片", null, new float[]{1, 2, 3}));

        assertThat(active.documentId()).isEqualTo(documentId);
        assertThat(active.attemptCount()).isEqualTo(2);
        assertThat(repository.advanceProgress(expired, KnowledgeIndexStage.PUBLISHING, 1, 1, now, Duration.ofMinutes(1)))
                .isFalse();
        assertThat(repository.complete(expired, profile, chunks, now)).isFalse();
        assertThat(repository.complete(active, profile, chunks, now)).isTrue();
        assertThat(repository.complete(active, profile, chunks, now)).isFalse();
        assertThat(database.queryForObject("SELECT status FROM knowledge_document WHERE id = ?", String.class, documentId))
                .isEqualTo("READY");
        assertThat(database.queryForList("""
                SELECT public.vector_dims(embedding) FROM knowledge_document_chunk WHERE document_id = ?
                """, Integer.class, documentId)).containsExactly(3);
    }

    @Test
    void indexesWordHeadingsTablesAndLegacyText(@Autowired JdbcTemplate database,
                                                @Autowired ApplicationContext applicationContext) throws Exception {
        String token = registerAndLogin("word_document_owner");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String legacyId = uploadWordDocument(knowledgeBaseId, token, "legacy.doc", "DOC", legacyWordDocument());
        String modernId = uploadWordDocument(knowledgeBaseId, token, "guide.docx", "DOCX", modernWordDocument());
        byte[] truncatedZip = {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00};
        String brokenId = uploadWordDocument(knowledgeBaseId, token, "broken.docx", "DOCX", truncatedZip);

        // 让本用例的文档立即可领取，并排在其他用例留下的待处理文档之前。
        assertThat(database.update("""
                UPDATE knowledge_document
                SET created_at = TIMESTAMPTZ '1900-01-01 00:00:00+00',
                    next_attempt_at = TIMESTAMPTZ '1900-01-01 00:00:00+00'
                WHERE knowledge_base_id = ?
                """, UUID.fromString(knowledgeBaseId))).isEqualTo(3);
        runDocumentIndex(applicationContext);

        for (String documentId : List.of(legacyId, modernId)) {
            var document = authenticatedRequest(DOCUMENTS + "/detail" + documentQuery(knowledgeBaseId, documentId), token);
            assertThat(assertEnvelope(send(document.GET().build()), 200, 200, "查询成功")
                    .<Map<String, Object>>read("$.data"))
                    .containsEntry("status", "READY")
                    .containsEntry("indexAttempts", 1)
                    .containsEntry("indexError", null);
        }
        var legacyChunks = assertEnvelope(send(authenticatedRequest(
                DOCUMENTS + "/chunks" + documentQuery(knowledgeBaseId, legacyId), token).GET().build()), 200, 200, "查询成功");
        assertThat(legacyChunks.<List<String>>read("$.data.records[*].content"))
                .anySatisfy(content -> assertThat(content).contains("Legacy Word synthetic body"));
        var modernChunks = assertEnvelope(send(authenticatedRequest(
                DOCUMENTS + "/chunks" + documentQuery(knowledgeBaseId, modernId), token).GET().build()), 200, 200, "查询成功");
        assertThat(modernChunks.<List<Map<String, Object>>>read("$.data.records"))
                .anySatisfy(chunk -> {
                    assertThat(chunk).containsEntry("headingPath", "实验手册");
                    assertThat((String) chunk.get("content")).contains("合成正文检测标记");
                })
                .anySatisfy(chunk -> {
                    assertThat(chunk).containsEntry("headingPath", "实验手册 > 参数示例");
                    assertThat((String) chunk.get("content")).contains("测试表格名称", "测试表格数值");
                });
        String brokenDocument = documentQuery(knowledgeBaseId, brokenId);
        var brokenDetail = send(authenticatedRequest(DOCUMENTS + "/detail" + brokenDocument, token).GET().build());
        assertThat(assertEnvelope(brokenDetail, 200, 200, "查询成功")
                .<Map<String, Object>>read("$.data"))
                .containsEntry("status", "FAILED")
                .containsEntry("indexAttempts", 1)
                .containsEntry("indexError", "DOCX 文档损坏或格式不受支持");
        assertThat(getPage(DOCUMENTS + "/chunks" + brokenDocument, token, 1, 20, 0)
                .<List<Object>>read("$.data.records")).isEmpty();

        var legacyHit = assertEnvelope(search(knowledgeBaseId, token, "Legacy Word synthetic body", 1), 200, 200, "检索成功");
        assertThat(legacyHit.<String>read("$.data.records[0].documentId")).isEqualTo(legacyId);
        var tableHit = assertEnvelope(search(knowledgeBaseId, token, "测试表格数值", 1), 200, 200, "检索成功");
        assertThat(tableHit.<Map<String, Object>>read("$.data.records[0]"))
                .containsEntry("documentId", modernId)
                .containsEntry("headingPath", "实验手册 > 参数示例");
    }

    @Test
    void indexesExcelAndPdfWithCitableSourceLocations(@Autowired JdbcTemplate database,
                                                      @Autowired ApplicationContext context) throws Exception {
        String token = registerAndLogin("excel_pdf_owner");
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        var app = issueOpenCredentials(token, "Excel 和 PDF 检索", List.of(knowledgeBaseId));

        var accountFile = uploadAccountFile(token, "设备.xlsx", "application/octet-stream", sampleWorkbook(false));
        assertThat(accountFile.<String>read("$.data.format")).isEqualTo("XLSX");
        var fileList = getFilePage(ACCOUNT_FILES + "?format=XLSX", token, 1, 20, 1);
        assertThat(fileList.<String>read("$.data.records[0].fileName")).isEqualTo("设备.xlsx");
        String modern = assertEnvelope(send(applicationRequest("POST", DOCUMENTS + "/link", token,
                Map.of("knowledgeBaseId", knowledgeBaseId, "fileId", accountFile.<String>read("$.data.id")))),
                201, 200).read("$.data.id");
        String legacy = assertEnvelope(send(documentUpload(knowledgeBaseId, token, "设备.xls", "application/vnd.ms-excel",
                sampleWorkbook(true))), 201, 200).read("$.data.id");
        String pdf = assertEnvelope(send(multipartDocumentUpload(openRequest(app, OPEN_DOCUMENTS), knowledgeBaseId,
                "guide.pdf", "application/pdf", samplePdf(true), null, null)), 201, 200).read("$.data.id");
        String scan = assertEnvelope(send(documentUpload(knowledgeBaseId, token, "scan.pdf", "application/pdf", samplePdf(false))),
                201, 200).read("$.data.id");

        for (String id : List.of(modern, legacy, pdf, scan)) {
            database.update("""
                    UPDATE knowledge_document SET created_at = '1880-01-01 00:00:00+00', next_attempt_at = '1880-01-01 00:00:00+00'
                    WHERE id = ?
                    """, UUID.fromString(id));
        }
        runDocumentIndex(context);
        runDocumentIndex(context);

        for (String id : List.of(modern, legacy)) {
            var excelChunks = getPage(DOCUMENTS + "/chunks" + documentQuery(knowledgeBaseId, id), token, 1, 20, 1);
            assertThat(excelChunks.<Map<String, Object>>read("$.data.records[0]"))
                    .containsEntry("sheetName", "设备清单").containsEntry("cellRange", "A1:D3");
            assertThat(excelChunks.<String>read("$.data.records[0].content"))
                    .contains("设备 > 编号：00012", "指标 > 占用比例：50.0%");
        }

        var pdfChunks = assertEnvelope(send(openRequest(app, OPEN_DOCUMENTS + "/chunks" + documentQuery(knowledgeBaseId, pdf))
                .GET().build()), 200, 200);
        assertThat(pdfChunks.<List<Integer>>read("$.data.records[*].pageNumber")).containsExactly(1, 3);
        assertThat(pdfChunks.<String>read("$.data.records[1].content")).contains("VFIO troubleshooting");
        assertThat(assertEnvelope(send(authenticatedRequest(DOCUMENTS + "/detail" + documentQuery(knowledgeBaseId, scan), token)
                .GET().build()), 200, 200).<Map<String, Object>>read("$.data"))
                .containsEntry("status", "FAILED").containsEntry("indexError", "PDF 没有可索引的文本层，扫描件需先进行 OCR");

        var found = assertEnvelope(openWrite(app, "POST", OPEN_SEARCH,
                Map.of("knowledgeBaseIds", List.of(knowledgeBaseId), "question", "VFIO troubleshooting 00012", "topK", 10)), 200, 200);
        assertThat(found.<List<Map<String, Object>>>read("$.data.records"))
                .anySatisfy(hit -> assertThat(hit).containsEntry("documentId", pdf).containsEntry("pageNumber", 3))
                .anySatisfy(hit -> assertThat(hit).containsEntry("documentId", modern)
                        .containsEntry("sheetName", "设备清单").containsEntry("cellRange", "A1:D3"));
    }

    private static byte[] sampleWorkbook(boolean legacy) throws IOException {
        try (Workbook workbook = legacy ? new HSSFWorkbook() : new XSSFWorkbook();
             var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("设备清单");
            var group = sheet.createRow(0);
            group.createCell(0).setCellValue("设备");
            group.createCell(2).setCellValue("指标");
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, 1));
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 2, 3));
            var header = sheet.createRow(1);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("编号");
            header.createCell(2).setCellValue("数量");
            header.createCell(3).setCellValue("占用比例");
            var row = sheet.createRow(2);
            row.createCell(0).setCellValue("VFIO 测试板");
            var code = row.createCell(1);
            code.setCellValue(12);
            var numberStyle = workbook.createCellStyle();
            numberStyle.setDataFormat(workbook.createDataFormat().getFormat("00000"));
            code.setCellStyle(numberStyle);
            row.createCell(2).setCellValue(4);
            var formula = row.createCell(3);
            formula.setCellFormula("C3/8");
            var ratioStyle = workbook.createCellStyle();
            ratioStyle.setDataFormat(workbook.createDataFormat().getFormat("0.0%"));
            formula.setCellStyle(ratioStyle);
            workbook.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(formula);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static byte[] samplePdf(boolean hasText) throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            if (hasText) {
                addPdfPage(document, "First page network adapter");
                document.addPage(new PDPage());
                addPdfPage(document, "VFIO troubleshooting on page three");
            } else {
                document.addPage(new PDPage());
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private static void addPdfPage(PDDocument document, String value) throws IOException {
        var page = new PDPage();
        document.addPage(page);
        try (var text = new PDPageContentStream(document, page)) {
            text.beginText();
            text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            text.newLineAtOffset(45, 720);
            text.showText(value);
            text.endText();
        }
    }

    @Test
    void rejectsInvalidUnsupportedAndOversizedDocuments() throws Exception {
        String token = registerAndLogin("document_validation");
        Path directory = accountFileDirectory(token);
        String knowledgeBaseId = createDocumentKnowledgeBase(token);
        String boundary = "jarvis-missing-file";
        var missingFile = send(authenticatedRequest(DOCUMENTS, token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(multipartField(boundary, "knowledgeBaseId", knowledgeBaseId)
                        + "\r\n--" + boundary + "--\r\n")).build());
        assertError(missingFile, 400, 1000, "缺少表单字段 file");
        byte[] text = "普通文本".getBytes(UTF_8);
        assertThat(assertEnvelope(send(documentUpload(null, token, "missing.txt", "text/plain", text)), 400, 1000)
                .<Object>read("$.data")).isNull();
        var empty = send(documentUpload(knowledgeBaseId, token, "empty.txt", "text/plain", new byte[0]));
        assertError(empty, 400, 4001, "文档内容不能为空");
        var invalidUtf8 = send(documentUpload(knowledgeBaseId, token, "invalid.txt", "text/plain", new byte[]{(byte) 0xC3, 0x28}));
        assertError(invalidUtf8, 400, 4001, "文档必须使用 UTF-8 编码且不能包含空字符");
        assertError(send(documentUpload(knowledgeBaseId, token, "forged.doc", "application/msword", text)),
                400, 4001, "文档内容与 DOC 格式不符");
        assertError(send(documentUpload(knowledgeBaseId, token, "forged.docx", "application/octet-stream", text)),
                400, 4001, "文档内容与 DOCX 格式不符");
        assertError(send(documentUpload(knowledgeBaseId, token, "forged.pdf", "application/pdf", text)),
                400, 4001, "文档内容与 PDF 格式不符");
        assertError(send(documentUpload(knowledgeBaseId, token, "forged.xlsx", "application/octet-stream", text)),
                400, 4001, "文档内容与 XLSX 格式不符");
        assertError(send(documentUpload(knowledgeBaseId, token, "report.png", "image/png", text)),
                415, 4002, "仅支持 TXT、Markdown、DOC、DOCX、XLS、XLSX 和 PDF 文档");
        var oversized = send(documentUpload(knowledgeBaseId, token, "large.txt", "text/plain",
                "x".repeat(64 * 1024 + 1).getBytes(UTF_8)));
        assertError(oversized, 413, 1008, "文件大小超过上传限制");
        assertThat(getPage(DOCUMENTS + knowledgeBaseQuery(knowledgeBaseId), token, 1, 20, 0)
                .<List<Object>>read("$.data.records")).isEmpty();
        try (var storedFiles = Files.walk(documentStorage)) {
            assertThat(storedFiles.filter(path -> path.startsWith(directory))
                    .filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void documentsAuthenticationKnowledgeBasesAndTheirDocuments() throws Exception {
        var response = send(request("/v3/api-docs").GET().build());
        assertThat(response.statusCode()).isEqualTo(200);

        var specification = JsonPath.parse(response.body());
        assertThat(specification.<String>read("$.info.title")).isEqualTo("Jarvis 知识库接口文档");
        assertThat(specification.<String>read("$.servers[0].description")).isEqualTo("当前服务地址");
        assertThat(specification.<String>read("$.components.securitySchemes.bearerAuth.scheme")).isEqualTo("bearer");
        assertThat(specification.<String>read("$.paths['/api/auth/register'].post.tags[0]")).isEqualTo("账号认证");
        assertThat(specification.<String>read("$.paths['/api/auth/register'].post.summary")).isEqualTo("注册账号");
        assertThat(specification.<Object>read("$.paths['/api/auth/me'].get.security[0].bearerAuth")).isNotNull();
        assertThat(specification.<Object>read("$.paths['/api/auth/logout'].post.security[0].bearerAuth")).isNotNull();
        String appearance = "$.paths['" + ACCOUNT_APPEARANCE + "']";
        assertThat(specification.<Object>read(appearance + ".get.security[0].bearerAuth")).isNotNull();
        assertThat(specification.<Object>read(appearance + ".put.security[0].bearerAuth")).isNotNull();
        var appearanceSchema = resolveSchema(specification,
                specification.read(appearance + ".put.requestBody.content['application/json'].schema"));
        assertThat(appearanceSchema.<List<String>>read("$.required"))
                .containsExactlyInAnyOrder("themeMode", "accent", "lightTheme", "darkTheme");
        assertThat(specification.<Map<String, Object>>read("$.paths").keySet())
                .noneMatch(path -> path.contains("{") || path.contains("}"));
        String knowledgeBaseCollection = "$.paths['" + KNOWLEDGE_BASES + "']";
        String knowledgeBaseDetail = "$.paths['" + KNOWLEDGE_BASES + "/detail']";
        assertThat(specification.<Map<String, Object>>read(knowledgeBaseCollection)).containsKeys("get", "post", "put", "delete");
        assertThat(specification.<Map<String, Object>>read(knowledgeBaseDetail)).containsKey("get");
        assertThat(specification.<Object>read(knowledgeBaseCollection + ".post.security[0].bearerAuth")).isNotNull();
        assertThat(specification.<Object>read(knowledgeBaseCollection + ".delete.security[0].bearerAuth")).isNotNull();
        var createKnowledgeBaseSchema = resolveSchema(specification,
                specification.read(knowledgeBaseCollection + ".post.requestBody.content['application/json'].schema"));
        assertThat(createKnowledgeBaseSchema.<List<String>>read("$..properties.fileIds.items.format")).contains("uuid");
        String documentCollection = "$.paths['" + DOCUMENTS + "']";
        String documentDetail = "$.paths['" + DOCUMENTS + "/detail']";
        assertThat(specification.<Map<String, Object>>read(documentCollection)).containsKeys("get", "post", "delete");
        assertThat(specification.<Map<String, Object>>read(documentDetail)).containsKey("get");
        assertThat(specification.<Object>read(documentCollection + ".post.security[0].bearerAuth")).isNotNull();
        String documentChunks = "$.paths['" + DOCUMENTS + "/chunks']";
        assertThat(specification.<Object>read(documentChunks + ".get.security[0].bearerAuth")).isNotNull();
        String documentLink = "$.paths['" + DOCUMENTS + "/link'].post";
        assertThat(specification.<Object>read(documentLink + ".security[0].bearerAuth")).isNotNull();
        var linkSchema = resolveSchema(specification,
                specification.read(documentLink + ".requestBody.content['application/json'].schema"));
        assertThat(linkSchema.<List<String>>read("$.required")).contains("knowledgeBaseId", "fileId");
        String documentReindex = "$.paths['" + DOCUMENTS + "/reindex'].post";
        assertThat(specification.<Object>read(documentReindex + ".security[0].bearerAuth")).isNotNull();
        assertThat(specification.<Map<String, Object>>read(documentReindex + ".responses")).containsKeys("202", "409");
        var reindexSchema = resolveSchema(specification,
                specification.read(documentReindex + ".requestBody.content['application/json'].schema"));
        assertThat(reindexSchema.<List<String>>read("$.required")).containsExactlyInAnyOrder("knowledgeBaseId", "documentId");
        String files = "$.paths['" + ACCOUNT_FILES + "']";
        String fileDownload = "$.paths['" + ACCOUNT_FILES + "/download'].get";
        assertThat(specification.<Map<String, Object>>read(files)).containsKeys("get", "post", "put", "delete");
        assertThat(specification.<List<String>>read(files + ".get.parameters[*].name"))
                .contains("page", "size", "name", "format", "referenced");
        assertThat(specification.<Object>read(fileDownload + ".security[0].bearerAuth")).isNotNull();
        assertRequiredUuidQuery(specification, fileDownload, "fileId");
        for (String collection : List.of(knowledgeBaseCollection, documentCollection, documentChunks)) {
            assertThat(specification.<List<String>>read(collection + ".get.parameters[*].name")).contains("page", "size");
        }
        for (String operation : List.of(knowledgeBaseDetail + ".get", knowledgeBaseCollection + ".delete",
                documentCollection + ".get", documentDetail + ".get", documentCollection + ".delete", documentChunks + ".get")) {
            assertRequiredUuidQuery(specification, operation, "knowledgeBaseId");
        }
        for (String operation : List.of(documentDetail + ".get", documentCollection + ".delete", documentChunks + ".get")) {
            assertRequiredUuidQuery(specification, operation, "documentId");
        }
        var updateSchema = resolveSchema(specification,
                specification.read(knowledgeBaseCollection + ".put.requestBody.content['application/json'].schema"));
        assertThat(updateSchema.<List<String>>read("$..properties.knowledgeBaseId.format")).contains("uuid");
        assertThat(updateSchema.<List<String>>read("$..required[*]")).contains("knowledgeBaseId");
        String searchOperation = "$.paths['" + SEARCH + "'].post";
        assertThat(specification.<Object>read(searchOperation + ".security[0].bearerAuth")).isNotNull();
        var searchSchema = resolveSchema(specification,
                specification.read(searchOperation + ".requestBody.content['application/json'].schema"));
        assertThat(searchSchema.<Map<String, Object>>read("$.properties"))
                .containsKeys("knowledgeBaseId", "knowledgeBaseIds", "question", "topK");
        assertThat(searchSchema.<String>read("$.properties.knowledgeBaseId.format")).isEqualTo("uuid");
        assertThat(searchSchema.<String>read("$.properties.knowledgeBaseIds.items.format")).isEqualTo("uuid");
        assertThat(searchSchema.<List<String>>read("$.required")).contains("question").doesNotContain("knowledgeBaseId");
        var uploadSchema = resolveSchema(specification,
                specification.read(documentCollection + ".post.requestBody.content['multipart/form-data'].schema"));
        assertThat(uploadSchema.<String>read("$.properties.file.format")).isEqualTo("binary");
        assertThat(uploadSchema.<String>read("$.properties.knowledgeBaseId.format")).isEqualTo("uuid");
        assertThat(uploadSchema.<Map<String, Object>>read("$.properties")).containsKeys("chunkSizeCharacters", "chunkOverlapCharacters");
        assertThat(uploadSchema.<List<String>>read("$.required")).contains("knowledgeBaseId", "file");

        String loginResponses = "$.paths['/api/auth/login'].post.responses";
        var loginSchema = resolveSchema(specification,
                specification.read(loginResponses + "['200'].content['application/json'].schema"));
        var tokenSchema = resolveSchema(specification, loginSchema.read("$.properties.data"));
        assertThat(tokenSchema.<Map<String, Object>>read("$.properties")).containsKey("accessToken");
        var errorSchema = resolveSchema(specification,
                specification.read(loginResponses + "['401'].content['application/json'].schema"));
        assertThat(errorSchema.<Map<String, Object>>read("$.properties")).containsKeys("code", "message");

        var page = send(request("/swagger-ui/index.html").GET().build());
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("lang=\"zh-CN\"", "Jarvis 知识库接口文档", "/swagger-ui-zh-cn.js");
        var translations = send(request("/swagger-ui-zh-cn.js").GET().build());
        assertThat(translations.statusCode()).isEqualTo(200);
        assertThat(translations.body()).contains("授权", "试用", "执行");
    }

    @Test
    void documentsOnlyOpenRoutesWithBothApplicationHeaders() throws Exception {
        var response = send(request("/v3/api-docs/open-api").GET().build());
        assertThat(response.statusCode()).isEqualTo(200);
        var specification = JsonPath.parse(response.body());
        var methodsByPath = Map.of(
                OPEN_KNOWLEDGE_BASES, List.of("get", "post", "put", "delete"),
                OPEN_KNOWLEDGE_BASES + "/detail", List.of("get"),
                OPEN_DOCUMENTS, List.of("get", "post", "delete"),
                OPEN_DOCUMENTS + "/detail", List.of("get"),
                OPEN_DOCUMENTS + "/reindex", List.of("post"),
                OPEN_DOCUMENTS + "/chunks", List.of("get"),
                OPEN_SEARCH, List.of("post"));
        assertThat(specification.<Map<String, Object>>read("$.paths").keySet())
                .containsExactlyInAnyOrderElementsOf(methodsByPath.keySet());
        var schemes = specification.<Map<String, Map<String, Object>>>read("$.components.securitySchemes");
        var appSchemes = schemes.entrySet().stream()
                .filter(entry -> "apiKey".equals(entry.getValue().get("type")) && "header".equals(entry.getValue().get("in")))
                .toList();
        assertThat(appSchemes).extracting(entry -> entry.getValue().get("name"))
                .containsExactlyInAnyOrder("X-App-Id", "X-App-Key");
        var schemeNames = appSchemes.stream().map(Map.Entry::getKey).toList();
        String catalog = "$.paths['" + OPEN_KNOWLEDGE_BASES + "'].get";
        String search = "$.paths['" + OPEN_SEARCH + "'].post";
        methodsByPath.forEach((path, methods) -> {
            String pathItem = "$.paths['" + path + "']";
            assertThat(specification.<Map<String, Object>>read(pathItem).keySet()).containsExactlyInAnyOrderElementsOf(methods);
            for (String method : methods) {
                assertThat(specification.<List<Map<String, Object>>>read(pathItem + "." + method + ".security"))
                        .singleElement().satisfies(requirement ->
                                assertThat(requirement.keySet()).containsExactlyInAnyOrderElementsOf(schemeNames));
            }
        });
        assertThat(specification.<List<String>>read(catalog + ".parameters[*].name")).contains("page", "size");
        var searchSchema = resolveSchema(specification, specification.read(search + ".requestBody.content['application/json'].schema"));
        assertThat(searchSchema.<Map<String, Object>>read("$.properties"))
                .containsKeys("knowledgeBaseId", "knowledgeBaseIds", "question", "topK");
        String create = "$.paths['" + OPEN_KNOWLEDGE_BASES + "'].post";
        var createSchema = resolveSchema(specification, specification.read(create + ".requestBody.content['application/json'].schema"));
        assertThat(createSchema.<List<List<String>>>read("$..required").stream().flatMap(List::stream).toList()).contains("name");
        String update = "$.paths['" + OPEN_KNOWLEDGE_BASES + "'].put";
        var updateSchema = resolveSchema(specification, specification.read(update + ".requestBody.content['application/json'].schema"));
        assertThat(updateSchema.<List<Map<String, Object>>>read("$..properties").stream()
                .flatMap(properties -> properties.keySet().stream()).toList()).contains("knowledgeBaseId").doesNotContain("enabled");
        String upload = "$.paths['" + OPEN_DOCUMENTS + "'].post";
        var uploadSchema = resolveSchema(specification, specification.read(upload + ".requestBody.content['multipart/form-data'].schema"));
        assertThat(uploadSchema.<Map<String, Object>>read("$.properties")).containsKeys("knowledgeBaseId", "file");
        assertRequiredUuidQuery(specification, "$.paths['" + OPEN_DOCUMENTS + "/chunks'].get", "documentId");

        var platform = send(request("/v3/api-docs/platform").GET().build());
        assertThat(platform.statusCode()).isEqualTo(200);
        var platformSpec = JsonPath.parse(platform.body());
        assertThat(platformSpec.<Map<String, Object>>read("$.paths")).containsKeys(APPLICATIONS, KNOWLEDGE_BASES)
                .doesNotContainKeys(OPEN_KNOWLEDGE_BASES, OPEN_SEARCH);
        assertThat(platformSpec.<Object>read("$.paths['" + APPLICATIONS + "'].post.security[0].bearerAuth")).isNotNull();
    }

    private static void assertRequiredUuidQuery(DocumentContext specification, String operation, String parameterName) {
        var parameters = specification.<List<Map<String, Object>>>read(operation + ".parameters");
        assertThat(parameters).filteredOn(parameter -> parameterName.equals(parameter.get("name")))
                .singleElement().satisfies(parameter -> {
                    assertThat(parameter).containsEntry("in", "query").containsEntry("required", true);
                    assertThat(JsonPath.parse(parameter).<String>read("$.schema.format")).isEqualTo("uuid");
                });
    }

    private static DocumentContext resolveSchema(DocumentContext specification, Object definition) {
        var schema = JsonPath.parse(definition);
        var fields = schema.<Map<String, Object>>read("$");
        if (fields.get("$ref") instanceof String reference) {
            String name = reference.substring(reference.lastIndexOf('/') + 1);
            return JsonPath.parse(specification.<Object>read("$.components.schemas['" + name + "']"));
        }
        return schema;
    }

    private static DocumentContext assertEnvelope(HttpResponse<String> response, int status, int code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(value -> assertThat(value).startsWith("application/json"));
        var body = JsonPath.parse(response.body());
        assertThat(body.<Map<String, Object>>read("$")).containsOnlyKeys("data", "code", "message")
                .containsEntry("code", code);
        assertThat(body.<String>read("$.message")).isNotBlank();
        return body;
    }

    private static DocumentContext assertEnvelope(HttpResponse<String> response, int status, int code, String message) {
        var body = assertEnvelope(response, status, code);
        assertThat(body.<String>read("$.message")).isEqualTo(message);
        return body;
    }

    private static void assertError(HttpResponse<String> response, int status, int code, String message) {
        var body = assertEnvelope(response, status, code, message);
        assertThat(body.<Object>read("$.data")).isNull();
    }

    private static void assertInvalidAppCredentials(HttpResponse<String> response) {
        assertThat(assertEnvelope(response, 401, 5002).<Object>read("$.data")).isNull();
    }

    private DocumentContext getPage(String path, String token, int page, int size, long total) throws Exception {
        return getPage(path, token, page, size, total, "查询成功");
    }

    private DocumentContext getFilePage(String path, String token, int page, int size, long total) throws Exception {
        return getPage(path, token, page, size, total, "文件列表查询成功");
    }

    private DocumentContext getPage(String path, String token, int page, int size, long total, String message)
            throws Exception {
        var response = send(authenticatedRequest(path, token).GET().build());
        var body = assertEnvelope(response, 200, 200, message);
        assertThat(body.<Map<String, Object>>read("$.data")).containsOnlyKeys("records", "page", "size", "total");
        assertThat(body.<Number>read("$.data.page").longValue()).isEqualTo(page);
        assertThat(body.<Number>read("$.data.size").longValue()).isEqualTo(size);
        assertThat(body.<Number>read("$.data.total").longValue()).isEqualTo(total);
        return body;
    }

    private void assertInvalidPagination(String path, String token) throws Exception {
        var response = send(authenticatedRequest(path, token).GET().build());
        assertThat(assertEnvelope(response, 400, 1000).<Object>read("$.data")).isNull();
    }

    private static void runDocumentIndex(ApplicationContext applicationContext) {
        // 直接执行一轮真实索引，其他用例继续禁用后台调度。
        var indexer = (KnowledgeDocumentIndexer) applicationContext.getAutowireCapableBeanFactory()
                .autowire(KnowledgeDocumentIndexer.class, AutowireCapableBeanFactory.AUTOWIRE_CONSTRUCTOR, false);
        indexer.poll();
    }

    private static void publishTestChunks(JdbcTemplate database, KnowledgeDocumentIndexRepository repository,
                                          String knowledgeBaseId, String documentId, EmbeddingProfile profile,
                                          List<Chunk> chunks) {
        publishTestChunks(database, repository, knowledgeBaseId, documentId, profile, 1, chunks);
    }

    private static void publishTestChunks(JdbcTemplate database, KnowledgeDocumentIndexRepository repository,
                                          String knowledgeBaseId, String documentId, EmbeddingProfile profile,
                                          int inputVersion, List<Chunk> chunks) {
        Instant now = Instant.now();
        UUID knowledgeBaseUuid = UUID.fromString(knowledgeBaseId);
        UUID documentUuid = UUID.fromString(documentId);
        UUID claimId = UUID.randomUUID();
        int claimed = database.update("""
                UPDATE knowledge_document
                SET status = 'PROCESSING', attempt_count = 1, claim_id = ?, lease_until = ?,
                    embedding_provider = ?, embedding_model = ?, embedding_dimensions = ?, embedding_input_version = ?
                WHERE id = ? AND knowledge_base_id = ? AND status = 'PENDING'
                """, claimId, now.plusSeconds(60).atOffset(ZoneOffset.UTC), profile.provider(), profile.model(),
                profile.dimensions(), inputVersion, documentUuid, knowledgeBaseUuid);
        assertThat(claimed).isEqualTo(1);
        var claim = new Claim(documentUuid, knowledgeBaseUuid, "MARKDOWN", claimId, 1, inputVersion);
        assertThat(repository.complete(claim, profile, chunks, now)).isTrue();
    }

    private static HttpServer startEmbeddingStub() throws IOException {
        HttpServer stubbing = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stubbing.createContext("/api/embed", exchange -> {
            try (exchange) {
                var request = JsonPath.parse(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                Object input = request.read("$.input");
                List<?> texts = input instanceof List<?> batch ? batch : List.of(input);
                if (texts.contains(SEARCH_CACHE_QUESTION)) {
                    SEARCH_CACHE_EMBEDDINGS.incrementAndGet();
                }
                boolean unavailable = texts.stream().anyMatch(text ->
                        text instanceof String query && query.contains(EMBEDDING_FAILURE_QUESTION));
                var responseBody = unavailable ? Map.of("error", "mock service unavailable") : Map.of(
                        "model", request.<String>read("$.model"),
                        "embeddings", texts.stream().map(AuthHttpTest::fakeEmbedding).toList(),
                        "prompt_eval_count", 1);
                byte[] response = JsonPath.parse(responseBody).jsonString().getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(unavailable ? 503 : 200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        stubbing.createContext("/gateway/v1/embeddings", exchange -> {
            try (exchange) {
                var request = JsonPath.parse(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                boolean matches = ALTERNATE_MODEL.equals(request.<String>read("$.model"))
                        && "Bearer test-alternate-key".equals(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] response = (matches ? "{\"data\":[{\"index\":0,\"embedding\":[0,1]}]}"
                        : "{\"error\":\"unexpected embedding profile\"}").getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(matches ? 200 : 400, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        stubbing.start();
        return stubbing;
    }

    private static List<Integer> fakeEmbedding(Object input) {
        boolean prefixedMixedQuery = input instanceof String query && query.startsWith("search_query:")
                && query.contains(MIXED_VERSION_QUESTION);
        return prefixedMixedQuery ? List.of(0, 1, 0) : List.of(1, 0, 0);
    }

    private String uploadSearchDocument(String knowledgeBaseId, String token, String fileName) throws Exception {
        var response = send(documentUpload(knowledgeBaseId, token, fileName, "text/markdown", "# 检索测试文档".getBytes(UTF_8)));
        return assertEnvelope(response, 201, 200, "文档上传成功").read("$.data.id");
    }

    private HttpResponse<String> search(String knowledgeBaseId, String token, String question, Integer topK) throws Exception {
        var fields = new LinkedHashMap<String, Object>();
        if (knowledgeBaseId != null) {
            fields.put("knowledgeBaseId", knowledgeBaseId);
        }
        fields.put("question", question);
        if (topK != null) {
            fields.put("topK", topK);
        }
        String body = JsonPath.parse(fields).jsonString();
        var target = token == null ? request(SEARCH) : authenticatedRequest(SEARCH, token);
        return send(target.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private HttpResponse<String> multiSearch(String token, List<String> knowledgeBaseIds, String question, int topK) throws Exception {
        return send(applicationRequest("POST", SEARCH, token,
                Map.of("knowledgeBaseIds", knowledgeBaseIds, "question", question, "topK", topK)));
    }

    private DocumentContext openCatalog(String appId, String appKey, int total) throws Exception {
        var body = assertEnvelope(send(appCredentialsRequest(OPEN_KNOWLEDGE_BASES + "?page=1&size=1", appId, appKey)
                .GET().build()), 200, 200);
        assertThat(body.<Number>read("$.data.page").intValue()).isEqualTo(1);
        assertThat(body.<Number>read("$.data.size").intValue()).isEqualTo(1);
        assertThat(body.<Number>read("$.data.total").intValue()).isEqualTo(total);
        return body;
    }

    private HttpResponse<String> openSearch(String appId, String appKey, String knowledgeBaseId, String question) throws Exception {
        String body = JsonPath.parse(Map.of("knowledgeBaseId", knowledgeBaseId, "question", question, "topK", 1)).jsonString();
        return send(appCredentialsRequest(OPEN_SEARCH, appId, appKey).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build());
    }

    private HttpRequest.Builder appCredentialsRequest(String path, String appId, String appKey) {
        return request(path).header("X-App-Id", appId).header("X-App-Key", appKey);
    }

    private OpenCredentials issueOpenCredentials(String token, String name, List<String> knowledgeBaseIds) throws Exception {
        var creation = assertEnvelope(send(applicationRequest("POST", APPLICATIONS, token,
                Map.of("name", name, "knowledgeBaseIds", knowledgeBaseIds))), 201, 200);
        return new OpenCredentials(creation.read("$.data.application.appId"), creation.read("$.data.appKey"));
    }

    private HttpRequest.Builder openRequest(OpenCredentials credentials, String path) {
        return appCredentialsRequest(path, credentials.appId(), credentials.appKey());
    }

    private HttpResponse<String> openWrite(OpenCredentials credentials, String method, String path, Map<String, ?> body)
            throws Exception {
        return send(openRequest(credentials, path).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JsonPath.parse(body).jsonString())).build());
    }

    private record OpenCredentials(String appId, String appKey) {
    }

    private HttpRequest applicationRequest(String method, String path, String token, Map<String, ?> fields) {
        return authenticatedRequest(path, token).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JsonPath.parse(fields).jsonString())).build();
    }

    private String registerAndLogin(String username) throws Exception {
        String body = credentials(username);
        assertEnvelope(send(post(REGISTER, body)), 201, 200, "账号创建成功");
        return login(body);
    }

    private static String credentials(String username) {
        return JsonPath.parse(Map.of("username", username, "password", "test-password-123")).jsonString();
    }

    private String login(String body) throws Exception {
        return assertEnvelope(send(post(LOGIN, body)), 200, 200, "登录成功").read("$.data.accessToken");
    }

    private String createDocumentKnowledgeBase(String token) throws Exception {
        var creation = send(createKnowledgeBase(token, "文档测试知识库"));
        return assertEnvelope(creation, 201, 200, "知识库创建成功").read("$.data.id");
    }

    private Path accountFileDirectory(String token) throws Exception {
        String ownerId = assertEnvelope(send(authenticatedRequest(ME, token).GET().build()), 200, 200).read("$.data.id");
        return documentStorage.resolve("files").resolve(UUID.fromString(ownerId).toString());
    }

    private DocumentContext uploadAccountFile(String token, String name, String mediaType, byte[] bytes) throws Exception {
        return assertEnvelope(send(multipartDocumentUpload(authenticatedRequest(ACCOUNT_FILES, token), null, name,
                mediaType, bytes, null, null)), 201, 200, "文件上传成功");
    }

    private String uploadWordDocument(String knowledgeBaseId, String token, String name, String format, byte[] bytes) throws Exception {
        var upload = assertEnvelope(send(documentUpload(knowledgeBaseId, token, name, "application/octet-stream", bytes)),
                201, 200, "文档上传成功");
        assertThat(upload.<Map<String, Object>>read("$.data"))
                .containsEntry("fileName", name)
                .containsEntry("format", format)
                .containsEntry("status", "PENDING")
                .containsEntry("sizeBytes", bytes.length);
        return upload.read("$.data.id");
    }

    private static byte[] legacyWordDocument() throws IOException {
        // Apache POI 空白文档模板，按 Apache License 2.0 分发。正文由此测试生成。
        // https://github.com/apache/poi/blob/trunk/test-data/document/empty.doc
        try (var template = Objects.requireNonNull(AuthHttpTest.class.getResourceAsStream("/word/empty.doc"));
             var document = new HWPFDocument(template);
             var output = new ByteArrayOutputStream()) {
            document.getRange().insertBefore("Legacy Word synthetic body");
            document.write(output);
            return output.toByteArray();
        }
    }

    private static byte[] modernWordDocument() throws IOException {
        try (var document = new XWPFDocument(); var output = new ByteArrayOutputStream()) {
            var firstHeading = document.createParagraph();
            firstHeading.setStyle("Heading1");
            firstHeading.createRun().setText("实验手册");
            document.createParagraph().createRun().setText("合成正文检测标记");
            var secondHeading = document.createParagraph();
            secondHeading.setStyle("Heading2");
            secondHeading.createRun().setText("参数示例");
            var row = document.createTable(1, 2).getRow(0);
            row.getCell(0).setText("测试表格名称");
            row.getCell(1).setText("测试表格数值");
            document.write(output);
            return output.toByteArray();
        }
    }

    private HttpRequest documentUpload(String knowledgeBaseId, String token, String fileName, String mediaType, byte[] content) {
        return documentUpload(knowledgeBaseId, token, fileName, mediaType, content, null, null);
    }

    private HttpRequest documentUpload(String knowledgeBaseId, String token, String fileName, String mediaType, byte[] content,
                                       Integer chunkSize, Integer chunkOverlap) {
        return multipartDocumentUpload(authenticatedRequest(DOCUMENTS, token), knowledgeBaseId, fileName, mediaType, content,
                chunkSize, chunkOverlap);
    }

    private HttpRequest multipartDocumentUpload(HttpRequest.Builder request, String knowledgeBaseId, String fileName,
                                                String mediaType, byte[] content, Integer chunkSize, Integer chunkOverlap) {
        String boundary = "jarvis-document-" + UUID.randomUUID();
        String header = "--%s\r\nContent-Disposition: form-data; name=\"file\"; filename=\"%s\"\r\nContent-Type: %s\r\n\r\n"
                .formatted(boundary, fileName, mediaType);
        var suffix = new StringBuilder();
        if (knowledgeBaseId != null) {
            suffix.append("\r\n").append(multipartField(boundary, "knowledgeBaseId", knowledgeBaseId));
        }
        if (chunkSize != null) {
            suffix.append("\r\n").append(multipartField(boundary, "chunkSizeCharacters", chunkSize));
        }
        if (chunkOverlap != null) {
            suffix.append("\r\n").append(multipartField(boundary, "chunkOverlapCharacters", chunkOverlap));
        }
        suffix.append("\r\n--").append(boundary).append("--\r\n");
        var body = HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(header),
                HttpRequest.BodyPublishers.ofByteArray(content),
                HttpRequest.BodyPublishers.ofString(suffix.toString()));
        return request.header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(body).build();
    }

    private static String multipartField(String boundary, String field, Object value) {
        return "--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s"
                .formatted(boundary, field, value);
    }

    private HttpRequest createKnowledgeBase(String token, String name) {
        return writeKnowledgeBase("POST", token, Map.of("name", name));
    }

    private HttpRequest updateKnowledgeBase(String knowledgeBaseId, String token, Map<String, ?> fields) {
        var body = new LinkedHashMap<String, Object>(fields);
        body.put("knowledgeBaseId", knowledgeBaseId);
        return writeKnowledgeBase("PUT", token, body);
    }

    private HttpRequest writeKnowledgeBase(String method, String token, Map<String, ?> fields) {
        String body = JsonPath.parse(fields).jsonString();
        return authenticatedRequest(KNOWLEDGE_BASES, token).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private static String knowledgeBaseQuery(String knowledgeBaseId) {
        return "?knowledgeBaseId=" + knowledgeBaseId;
    }

    private static String documentQuery(String knowledgeBaseId, String documentId) {
        return knowledgeBaseQuery(knowledgeBaseId) + "&documentId=" + documentId;
    }

    private HttpRequest.Builder authenticatedRequest(String path, String token) {
        return request(path).header("Authorization", "Bearer " + token);
    }

    private HttpRequest post(String path, String body) {
        return request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
