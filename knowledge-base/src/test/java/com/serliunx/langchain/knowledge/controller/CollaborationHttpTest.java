package com.serliunx.langchain.knowledge.controller;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证组织继承、文档白名单、公开范围、申请审批和分享口令的隔离。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "jarvis.s3.enabled=false", "jarvis.knowledge.document-storage-bucket=",
        "jarvis.knowledge.index.enabled=false", "jarvis.security.session.ttl=2m"
})
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_REDIS_URL", matches = "rediss?://.+")
class CollaborationHttpTest {
    private static final String URL = System.getenv("JARVIS_TEST_DB_URL");
    private static final String USER = System.getenv("JARVIS_TEST_DB_USER");
    private static final String PASSWORD = System.getenv("JARVIS_TEST_DB_PASSWORD");
    private static final String SCHEMA = "collab_" + UUID.randomUUID().toString().replace("-", "");
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final String KB = "/api/knowledge-bases";
    private static final String API = "/api/collaboration/";
    private static final String READ = "/api/public/library-content";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate db;

    @Autowired
    private ResourceUsageService usage;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url", () -> URL);
        props.add("spring.datasource.username", () -> USER);
        props.add("spring.datasource.password", () -> PASSWORD);
        props.add("spring.datasource.hikari.schema", () -> SCHEMA);
        props.add("spring.flyway.url", () -> URL);
        props.add("spring.flyway.user", () -> USER);
        props.add("spring.flyway.password", () -> PASSWORD);
        props.add("spring.flyway.default-schema", () -> SCHEMA);
        props.add("spring.flyway.schemas", () -> SCHEMA);
        props.add("spring.flyway.create-schemas", () -> true);
        props.add("spring.data.redis.url", () -> System.getenv("JARVIS_TEST_REDIS_URL"));
        props.add("jarvis.workload.key-prefix", () -> "test:" + SCHEMA + ":work:");
        props.add("jarvis.security.session.key-prefix", () -> "test:" + SCHEMA + ":");
    }

    @AfterAll
    static void clean() throws SQLException {
        CLIENT.close();
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void membershipAndDocumentPermissionsAreEvaluatedAtReadTime() throws Exception {
        var owner = register("team_lead");
        var admin = login(owner);
        var person = register("team_reader");
        var member = login(person);
        String lib = send(admin, "POST", KB, Map.of("name", "内部手册"), 201).read("$.data.id");
        UUID file = db.queryForObject("""
                INSERT INTO knowledge_file(owner_account_id,file_name,format,size_bytes)
                VALUES (?,'manual.txt','TXT',3) RETURNING id
                """,UUID.class,owner.id());
        UUID doc = db.queryForObject("""
                INSERT INTO knowledge_document(knowledge_base_id,file_id,file_name,format,size_bytes)
                VALUES (?,?,'manual.txt','TXT',3) RETURNING id
                """,UUID.class,UUID.fromString(lib),file);
        String team = send(admin,"POST",API+"teams",Map.of("name","部门协作"),200).read("$.data");
        String unit = send(admin,"POST",API+"units",
                Map.of("teamId",team,"name","运维组","kind","GROUP"),200).read("$.data");
        send(admin,"POST",API+"members",
                Map.of("teamId",team,"username","team_reader","unitId",unit),200);
        send(admin,"PUT",API+"grants",
                Map.of("knowledgeBaseId",lib,"unitId",unit,"accessLevel",1),200);
        String documents = API+"documents?knowledgeBaseId="+lib;
        assertThat(send(member,"GET",documents,null,200).<Integer>read("$.data.total")).isOne();
        send(member,"DELETE",documents+"&documentId="+doc,null,403);
        send(member,"GET",KB+"/detail?knowledgeBaseId="+lib,null,404);
        send(admin,"PUT",API+"visibility",
                Map.of("knowledgeBaseId",lib,"documentId",doc.toString(),"restricted",true),200);
        assertThat(send(member,"GET",documents,null,200).<Integer>read("$.data.total")).isZero();
        send(member,"GET",API+"chunks?knowledgeBaseId="+lib+"&documentId="+doc,null,404);
        assertThat(send(member,"POST",API+"search",
                Map.of("knowledgeBaseId",lib,"question","运维"),200).<java.util.List<?>>read("$.data")).isEmpty();
        send(admin,"PUT",API+"grants",
                Map.of("knowledgeBaseId",lib,"documentId",doc.toString(),"username","team_reader","accessLevel",2),200);
        assertThat(send(member,"GET",documents,null,200).<Integer>read("$.data.records[0].accessLevel")).isOne();
        // 服务端可见文档超过 100 个时仍为一次检索，公开调用方的筛选上限保持 100。
        db.update("""
                WITH files AS (
                    INSERT INTO knowledge_file(owner_account_id,file_name,format,size_bytes)
                    SELECT ?,'public-'||n||'.txt','TXT',5 FROM generate_series(1,100) n
                    RETURNING id,file_name
                )
                INSERT INTO knowledge_document(knowledge_base_id,file_id,file_name,format,size_bytes,status)
                SELECT ?,id,file_name,'TXT',5,'FAILED' FROM files
                """,owner.id(),UUID.fromString(lib));
        var ids = db.queryForList("SELECT id::text FROM knowledge_document WHERE knowledge_base_id=?",
                String.class,UUID.fromString(lib));
        assertThat(ids).hasSize(101);
        send(admin,"POST",KB+"/search",Map.of("knowledgeBaseId",lib,"question","运维",
                "filters",Map.of("documentIds",ids)),400);
        send(member,"POST",API+"search",Map.of("knowledgeBaseId",lib,"question","运维"),200);
        assertThat(usage.usage(person.id()).get("dailySearches")).isEqualTo(2);
        send(admin,"DELETE",API+"members?teamId="+team+"&accountId="+person.id()+"&unitId="+unit,null,200);
        send(member,"GET",documents,null,404);
    }

    @Test
    void requestsAndRevocableSharingRespectPublicationAndVisitLimit() throws Exception {
        var owner = login(register("publisher"));
        var member = login(register("subscriber"));
        String lib = send(owner,"POST",KB,Map.of("name","知识广场"),201).read("$.data.id");
        send(owner,"PUT",API+"publication",Map.of("knowledgeBaseId",lib,"visibility","LISTED"),200);
        send(null,"POST",READ,Map.of("knowledgeBaseId",lib),404);
        send(member,"PUT",API+"follow",Map.of("knowledgeBaseId",lib,"subscribed",true,"favorite",true),200);
        send(member,"POST",API+"requests",Map.of("knowledgeBaseId",lib,"requestedLevel",2),200);
        String id = send(owner,"GET",API+"requests?knowledgeBaseId="+lib,null,200).read("$.data.records[0].id");
        var approval = Map.of("requestId",id,"approve",true);
        send(owner,"POST",API+"requests/review",approval,200);
        send(owner,"POST",API+"requests/review",approval,409);
        assertThat(send(member,"GET",API+"libraries",null,200).<Integer>read("$.data.records[0].accessLevel")).isEqualTo(2);
        send(owner,"PUT",API+"publication",Map.of("knowledgeBaseId",lib,"visibility","PUBLIC"),200);
        send(null,"POST",READ,Map.of("knowledgeBaseId",lib),200);
        assertThat(send(member,"GET",API+"catalog?filter=UNREAD",null,200).<Integer>read("$.data.total")).isOne();
        var issue = Map.of("knowledgeBaseId",lib,"password","sample-code","maxViews",1,
                "expiresAt",java.time.OffsetDateTime.now().plusHours(1).toString());
        send(member,"POST",API+"links",issue,403);
        var link = send(owner,"POST",API+"links",issue,200);
        String key = link.read("$.data.key");
        send(null,"POST",READ,Map.of("key",key,"password","wrong"),401);
        var visit = Map.of("key",key,"password","sample-code");
        String ticket = send(null,"POST",READ,visit,200).read("$.data.ticket");
        send(null,"POST",READ,visit,410);
        send(null,"POST",READ,Map.of("ticket",ticket,"page",2),200);
        send(owner,"DELETE",API+"links?linkId="+link.<String>read("$.data.linkId"),null,200);
        send(null,"POST",READ,Map.of("ticket",ticket),410);
    }

    private Owner register(String name) throws Exception {
        var credentials = Map.of("username", name, "password", "test-password-123");
        var body = send(null, "POST", "/api/auth/register", credentials, 201);
        return new Owner(UUID.fromString(body.read("$.data.id")), credentials);
    }

    private Credential login(Owner owner) throws Exception {
        var result = send(null, "POST", "/api/auth/login", owner.credentials(), 200);
        return new Credential(result.read("$.data.accessToken"));
    }

    private DocumentContext send(Credential auth, String method, String path, Object data, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
        if (auth != null) {
            request.header("Authorization", "Bearer " + auth.token());
        }
        var body = data == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JsonPath.parse(data).jsonString());
        var response = CLIENT.send(request.header("Content-Type", "application/json").method(method, body).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(expected);
        return JsonPath.parse(response.body());
    }

    private record Owner(UUID id, Map<String, String> credentials) {}
    private record Credential(String token) {}
}
