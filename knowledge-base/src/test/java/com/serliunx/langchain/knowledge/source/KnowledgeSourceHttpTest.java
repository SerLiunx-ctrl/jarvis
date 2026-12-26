package com.serliunx.langchain.knowledge.source;

import com.jayway.jsonpath.JsonPath;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseRequest;
import com.serliunx.langchain.knowledge.service.AuthService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentService;
import com.serliunx.langchain.knowledge.service.KnowledgeFileService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 使用隔离的数据库模式、会话前缀和本地临时文件验证数据源任务及 Office 接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "jarvis.s3.enabled=false", "jarvis.knowledge.document-storage-bucket=",
        "jarvis.knowledge.index.enabled=false", "jarvis.knowledge.sources.poll-interval=1h",
        "jarvis.knowledge.sources.allowed-hosts=docs.example.org"
})
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_REDIS_URL", matches = "rediss?://.+")
class KnowledgeSourceHttpTest {
    private static final String URL = System.getenv("JARVIS_TEST_DB_URL");
    private static final String USER = System.getenv("JARVIS_TEST_DB_USER");
    private static final String PASSWORD = System.getenv("JARVIS_TEST_DB_PASSWORD");
    private static final String SCHEMA = "jarvis_sources_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final String SOURCES = "/api/data-sources";

    @TempDir
    static Path storage;

    @LocalServerPort
    int port;

    @Autowired
    AuthService auth;

    @Autowired
    KnowledgeBaseService libraries;

    @Autowired
    KnowledgeFileService files;

    @Autowired
    KnowledgeDocumentService documents;

    @Autowired
    KnowledgeSourceWorker worker;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    SourceHttp remote;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> URL);
        registry.add("spring.datasource.username", () -> USER);
        registry.add("spring.datasource.password", () -> PASSWORD);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
        registry.add("spring.flyway.url", () -> URL);
        registry.add("spring.flyway.user", () -> USER);
        registry.add("spring.flyway.password", () -> PASSWORD);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.create-schemas", () -> true);
        registry.add("spring.data.redis.url", () -> System.getenv("JARVIS_TEST_REDIS_URL"));
        registry.add("jarvis.security.session.key-prefix", () -> "jarvis:test:session:" + SCHEMA + ":");
        registry.add("jarvis.knowledge.document-storage-path", () -> storage.toString());
    }

    @AfterAll
    static void release() throws SQLException {
        CLIENT.close();
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void reusesFilesAndVersionsWithoutGrantingCrossAccountAccess() throws Exception {
        var owner = auth.register("sourceowner", "test-password").id();
        auth.register("otherowner", "test-password");
        var token = auth.login("sourceowner", "test-password").accessToken();
        var other = auth.login("otherowner", "test-password").accessToken();
        var library = libraries.create(owner, new KnowledgeBaseRequest("同步验证", null, null, null, null, null),
                List.of()).id();
        String create = """
                {"name":"指南","knowledgeBaseId":"%s","sourceType":"WEB",
                 "location":"https://docs.example.org/guide","intervalMinutes":5}
                """.formatted(library);
        send("GET", SOURCES, null, null, 401);
        assertThat(send("GET", SOURCES + "/options", null, token, 200)).contains("docs.example.org");
        send("POST", SOURCES, create, other, 404);
        send("POST", SOURCES, create.replace("docs.example.org", "other.example.org"), token, 400);
        send("POST", SOURCES, create.replace("/guide", "/guide?token=private"), token, 400);
        String id = JsonPath.read(send("POST", SOURCES, create, token, 201), "$.data.id");
        send("POST", SOURCES, create, token, 409);
        String sync = "{\"sourceId\":\"" + id + "\"}";
        send("POST", SOURCES + "/sync", sync, other, 404);
        send("POST", SOURCES + "/sync", sync, token, 409);
        when(remote.fetch(eq(URI.create("https://docs.example.org/guide")), eq("GET"), eq(Map.of()), anyInt()))
                .thenReturn(html("初版"), html("初版"), html("修订版"))
                .thenThrow(new IOException("sensitive token"));
        worker.poll();
        assertThat(send("GET", SOURCES, null, token, 200)).contains("SUCCESS", "新增 1 份");
        var page = new PageQuery(1, 20);
        var item = documents.list(owner, library, page, null, null, null).records().getFirst();
        assertThat(files.find(owner, item.fileId()).currentVersion()).isEqualTo(1);
        jdbc.update("UPDATE knowledge_data_source SET next_run_at = now() WHERE id = ?", UUID.fromString(id));
        worker.poll();
        assertThat(send("GET", SOURCES, null, token, 200)).contains("未变化 1 份");
        assertThat(files.find(owner, item.fileId()).currentVersion()).isEqualTo(1);
        send("POST", SOURCES + "/sync", sync, token, 202);
        worker.poll();
        assertThat(send("GET", SOURCES, null, token, 200)).contains("更新 1 份");
        assertThat(files.find(owner, item.fileId()).currentVersion()).isEqualTo(2);
        assertThat(documents.list(owner, library, page, null, null, null).total()).isEqualTo(1);
        send("POST", SOURCES + "/sync", sync, token, 202);
        worker.poll();
        assertThat(send("GET", SOURCES, null, token, 200)).contains("FAILED").doesNotContain("sensitive token");
        var update = sync.replace("}", ",\"name\":\"手动\",\"intervalMinutes\":0}");
        assertThat(send("PUT", SOURCES, update, token, 200)).contains("手动");
        assertThat(send("GET", SOURCES + "?page=2&size=1", null, token, 200)).contains("\"total\":1", "\"records\":[]");
        assertThat(send("GET", SOURCES, null, other, 200)).contains("\"total\":0");
        send("DELETE", SOURCES + "?sourceId=" + id, null, other, 404);
        send("DELETE", SOURCES + "?sourceId=" + id, null, token, 200);
        try (var content = files.openDownload(owner, item.fileId()).content()) {
            assertThat(new String(content.readAllBytes(), UTF_8)).contains("修订版").doesNotContain("恶意脚本");
        }
        auth.logout(token);
        auth.logout(other);
    }

    @Test
    void rejectsEntireBatchWhenSecondFileHasInvalidHeader() throws Exception {
        var owner = auth.register("batchowner", "test-password").id();
        var token = auth.login("batchowner", "test-password").accessToken();
        var archive = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(archive)) {
            for (String name : List.of("repo/readme.md", "repo/invalid.png")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("plain text".getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        when(remote.fetch(eq(URI.create("https://docs.example.org/archive.zip")), eq("GET"), eq(Map.of()), anyInt()))
                .thenReturn(new SourceHttp.Response(archive.toByteArray(), "application/zip"));
        send("POST", SOURCES, """
                {"name":"仓库","sourceType":"GIT","location":"https://docs.example.org/archive.zip","intervalMinutes":0}
                """, token, 201);
        worker.poll();
        assertThat(send("GET", SOURCES, null, token, 200)).contains("FAILED");
        assertThat(files.list(owner, null, null, null, null, null, null, new PageQuery(1, 20)).total()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_source_file WHERE owner_account_id = ?",
                Long.class, owner)).isZero();
        auth.logout(token);
    }

    @Test
    void previewsWordAndQueriesExcelWithinFileOwnerScope() throws Exception {
        var owner = auth.register("officeowner", "test-password").id();
        auth.register("outsider", "test-password");
        var token = auth.login("officeowner", "test-password").accessToken();
        var other = auth.login("outsider", "test-password").accessToken();
        var bytes = new ByteArrayOutputStream();
        try (var word = new XWPFDocument()) {
            word.createParagraph().createRun().setText("文档原文");
            word.write(bytes);
        }
        var doc = files.upload(owner, "sample.docx", bytes.size(), new ByteArrayInputStream(bytes.toByteArray()));
        String word = "/api/files/preview/word?fileId=" + doc.id();
        send("GET", word, null, other, 404);
        assertThat(send("GET", word, null, token, 200)).contains("文档原文");
        bytes.reset();
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("报价单");
            sheet.createRow(0).createCell(0).setCellValue("含税价");
            sheet.createRow(2).createCell(0).setCellValue(9.5);
            sheet.createRow(3).createCell(0).setCellValue(3);
            workbook.write(bytes);
        }
        var xls = files.upload(owner, "sample.xlsx", bytes.size(), new ByteArrayInputStream(bytes.toByteArray()));
        var excel = "/api/files/preview/spreadsheet";
        String query = """
                {"fileId":"%s","sheetName":"报价单","sumColumn":"A","size":1,
                "filters":[{"column":"A","operator":"GTE","value":"3"}]}
                """.formatted(xls.id());
        send("POST", excel, query, other, 404);
        assertThat(send("POST", excel, query, token, 200)).contains("\"sum\":\"12.5\"", "\"numericCount\":2", "\"number\":3");
        send("POST", excel, query.replace("\"size\":1", "\"size\":101"), token, 400);
        auth.logout(token);
        auth.logout(other);
    }

    private static SourceHttp.Response html(String text) {
        String markup = "<html><title>标题</title><article><script>恶意脚本</script><p>" + text + "</p></article></html>";
        return new SourceHttp.Response(markup.getBytes(UTF_8), "text/html");
    }

    private String send(String method, String path, String json, String token, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        if (json != null) {
            request.header("Content-Type", "application/json");
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        var response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body();
    }
}
