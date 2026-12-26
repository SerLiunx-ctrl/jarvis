package com.serliunx.langchain.knowledge.controller;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.service.WorkloadService;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 使用独立测试模式和 Redis 键前缀，验证平台、开放接口和 MCP 权限以及跨账号会话隔离。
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
class PermissionEnforcementHttpTest {
    private static final String URL = System.getenv("JARVIS_TEST_DB_URL");
    private static final String USER = System.getenv("JARVIS_TEST_DB_USER");
    private static final String PASSWORD = System.getenv("JARVIS_TEST_DB_PASSWORD");
    private static final String SCHEMA = "permission_" + UUID.randomUUID().toString().replace("-", "");
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final String KB = "/api/knowledge-bases";
    private static final String APPS = "/api/applications";
    private static final String OPEN = "/api/open/v1/knowledge-bases";
    private static final String MCP = "/api/open/v1/mcp";
    private static final String SESSIONS = "/api/account/sessions";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate db;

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
    void publishesRequiredOperationsInSwagger() throws Exception {
        var open = send(null, "GET", "/v3/api-docs/open-api", null, 200);
        assertThat(open.<List<String>>read("$.paths['/api/open/v1/knowledge-bases/search'].post['x-permissions']"))
                .containsExactly("open:search");
        var platform = send(null, "GET", "/v3/api-docs/platform", null, 200);
        assertThat(platform.<List<String>>read("$.paths['/api/applications/webhook'].put['x-permissions']"))
                .containsExactly("application:manage", "open:webhook");
        assertThat(platform.<Map<String, Object>>read("$.paths['/api/admin/sessions']"))
                .containsKeys("get", "delete");
    }

    @Test
    void isolatesPersonalSessionsAndRestrictsAdministrativeRevocation() throws Exception {
        var account = register("session_owner");
        var first = login(account);
        var second = login(account);
        var operator = register("session_operator");
        var other = login(operator);
        String admin = "/api/admin/sessions?accountId=" + account.id();
        var mine = send(first, "GET", SESSIONS, null, 200);
        assertThat(mine.<Integer>read("$.data.total")).isEqualTo(2);
        assertThat(mine.jsonString()).doesNotContain(first.token(), second.token());
        assertThat(mine.<List<Boolean>>read("$.data.records[*].current")).containsExactlyInAnyOrder(true, false);
        String sessionId = mine.<List<String>>read("$.data.records[?(@.current == true)].sessionId").getFirst();
        assertThat(send(first, "GET", SESSIONS + "?page=3&size=1", null, 200)
                .<List<Object>>read("$.data.records")).isEmpty();
        send(other, "DELETE", SESSIONS + "?sessionId=" + sessionId, null, 200);
        send(first, "GET", "/api/auth/me", null, 200);
        send(other, "GET", admin, null, 403);
        send(other, "DELETE", admin + "&sessionId=" + sessionId, null, 403);
        db.update("INSERT INTO sys_account_role SELECT ?,id FROM sys_role WHERE code='SUPER_ADMIN'", operator.id());
        assertThat(send(other, "GET", admin, null, 200).<Integer>read("$.data.total")).isEqualTo(2);
        send(other, "DELETE", admin + "&sessionId=" + sessionId, null, 200);
        send(first, "GET", "/api/auth/me", null, 401);
        send(second, "GET", "/api/auth/me", null, 200);
        send(other, "DELETE", "/api/admin/sessions/all?accountId=" + account.id(), null, 200);
        send(second, "GET", "/api/auth/me", null, 401);
        send(login(account), "GET", "/api/auth/me", null, 200);
        send(first, "GET", "/api/auth/me", null, 401);
        send(other, "DELETE", SESSIONS + "/all", null, 200);
        send(other, "GET", "/api/auth/me", null, 401);
        db.update("DELETE FROM sys_account_role WHERE account_id=? AND role_id IN "
                + "(SELECT id FROM sys_role WHERE code='SUPER_ADMIN')", operator.id());
    }

    @Test
    void enforcesPolicyChangesWithoutReissuingAccessToken() throws Exception {
        var owner = register("guard_owner");
        var token = login(owner);
        assertThat(db.queryForObject("SELECT last_login_at IS NOT NULL FROM account WHERE id=?", Boolean.class,
                owner.id())).isTrue();
        send(token, "GET", KB, null, 200);
        permission(owner, "kb:list", false);
        assertThat(send(token, "GET", KB, null, 403).<Integer>read("$.code")).isEqualTo(8001);
        send(token, "GET", "/api/auth/me", null, 200);
        permission(owner, "document:upload", false);
        send(token, "POST", KB, Map.of("name", "带文件", "fileIds", List.of(UUID.randomUUID().toString())), 403);
        send(token, "POST", KB + "/documents/batch", Map.of("action", "LINK"), 403);
        permission(owner, "document:delete", false);
        send(token, "POST", KB + "/documents/batch", Map.of("action", "UNLINK"), 403);
        permission(owner, "kb:rebuild", false);
        send(token, "POST", KB + "/documents/batch", Map.of("action", "REINDEX"), 403);
        send(token, "GET", APPS + "/webhook?appId=" + UUID.randomUUID(), null, 403);
        permission(owner, "kb:list", true);
        send(token, "GET", KB, null, 200);
        db.update("UPDATE account SET enabled=false WHERE id=?", owner.id());
        send(token, "GET", KB, null, 403);
        send(token, "GET", "/api/auth/me", null, 403);
        assertThat(send(null, "POST", "/api/auth/login", owner.credentials(), 403).<Integer>read("$.code"))
                .isEqualTo(2006);
    }

    @Test
    void rejectsUnopenedOperationsBeforeChargingApplicationQuota() throws Exception {
        var owner = register("open_quota");
        var token = login(owner);
        var result = send(token, "POST", APPS, Map.of("name", "限额验证",
                "policy", Map.of("dailyQuota", 1, "grants", List.of())), 201);
        var app = new Credential(result.read("$.data.application.appId"), result.read("$.data.appKey"));
        send(app, "GET", OPEN, null, 403);
        permission(owner, "open:kb:list", true);
        send(app, "GET", OPEN, null, 200);
        send(app, "GET", OPEN, null, 429);
    }

    @Test
    void intersectsOpenOperationsWithExplicitAndLegacyGrantsAndMcp() throws Exception {
        var owner = register("open_policy");
        var token = login(owner);
        String id = send(token, "POST", KB, Map.of("name", "受限测试库"), 201).read("$.data.id");
        var legacy = application(token, id);
        send(legacy, "GET", OPEN, null, 403);
        var explicit = Map.of("knowledgeBaseId", id, "permissions", List.of("MANAGE"));
        send(token, "POST", APPS, Map.of("name", "越权应用", "policy", Map.of("grants", List.of(explicit))), 403);
        permission(owner, "open:kb:list", true);
        permission(owner, "open:kb:create", true);
        permission(owner, "open:mcp", true);
        assertThat(send(legacy, "GET", OPEN, null, 200).<Integer>read("$.data.total")).isEqualTo(1);
        send(legacy, "POST", OPEN, Map.of("name", "禁止自动提权"), 403);
        var app = application(token, id);
        var created = send(app, "POST", OPEN, Map.of("name", "创建时仅元数据"), 201);
        String newId = created.read("$.data.id");
        permission(owner, "open:kb:delete", true);
        send(app, "DELETE", OPEN + "?knowledgeBaseId=" + newId, null, 404);
        send(app, "DELETE", OPEN + "?knowledgeBaseId=" + id, null, 404);
        permission(owner, "open:kb:delete", false);
        send(token, "PUT", APPS, Map.of("appId", app.id(), "policy", Map.of("grants", List.of(explicit))), 403);
        var tools = Map.of("jsonrpc", "2.0", "method", "tools/list", "id", 1);
        assertThat(send(app, "POST", MCP, tools, 200).<List<String>>read("$.result.tools[*].name"))
                .containsExactly("list_knowledge_bases");
        var call = Map.of("jsonrpc", "2.0", "method", "tools/call", "id", 2,
                "params", Map.of("name", "list_documents", "arguments", Map.of("knowledgeBaseId", id)));
        assertThat(send(app, "POST", MCP, call, 200).<Boolean>read("$.result.isError")).isTrue();
        permission(owner, "open:mcp", false);
        send(app, "POST", MCP, tools, 403);
        permission(owner, "open:kb:list", false);
        send(app, "GET", OPEN, null, 403);
        db.update("UPDATE account SET enabled=false WHERE id=?", owner.id());
        send(app, "GET", OPEN, null, 401);
    }

    @Test
    void administersRolesOverridesAndRevocationsAtomically() throws Exception {
        String users = "/api/admin/accounts";
        String roles = "/api/admin/roles";
        String templates = "/api/admin/templates";
        String personal = "/api/account/access";
        var manager = register("iam_manager");
        var admin = login(manager);
        var user = register("iam_member");
        var member = login(user);
        send(admin, "GET", users, null, 403);
        db.update("INSERT INTO sys_account_role SELECT ?,id FROM sys_role WHERE code='SUPER_ADMIN'", manager.id());
        var adminData = send(admin,"GET",personal,null,200);
        var catalog = send(admin, "GET", "/api/admin/permissions", null, 200);
        assertThat(catalog.<List<String>>read("$.data[*].code"))
                .contains("kb:tasks", "kb:versions", "kb:transfer")
                .doesNotContain("kb:assistant")
                .noneMatch(code -> code.startsWith("open:agent:"));
        var mine = send(member,"GET",personal,null,200);
        var roleIds = mine.<List<String>>read("$.data.roleIds");
        String templateId = mine.read("$.data.templateId");
        assertThat(mine.<List<String>>read("$.data.permissions")).doesNotContain("system:admin","open:search");
        assertThat(mine.<Integer>read("$.data.limits.libraries")).isEqualTo(5);
        var demotion = Map.of("accountId",manager.id().toString(),"policyVersion",adminData.read("$.data.policyVersion"),
                "enabled",true,"roleIds",roleIds,"templateId",templateId,"allow",List.of(),"deny",List.of(),"overrides",Map.of());
        send(admin,"PUT",users,demotion,409);
        send(admin,"POST",roles,Map.of("name","越权","permissions",List.of("system:admin")),400);
        var role = send(admin,"POST",roles,Map.of("name","验收角色","permissions",List.of("kb:create","kb:list")),200);
        String roleId = role.read("$.data.id");
        Map<String,Object> limits = mine.read("$.data.limits");
        limits.put("libraries",2);
        var template = send(admin,"POST",templates,Map.of("name","小型模板","limits",limits),200);
        String small = template.read("$.data.id");
        var edit = new java.util.HashMap<String,Object>();
        edit.put("accountId", user.id().toString());
        edit.put("enabled",true);
        edit.put("policyVersion",1);
        edit.put("roleIds",List.of(roleId));
        edit.put("templateId",small);
        edit.put("allow",List.of("open:search"));
        edit.put("deny",List.of("kb:create"));
        edit.put("overrides",Map.of("libraries",1));
        send(admin,"PUT",users,edit,200);
        send(admin,"PUT",users,edit,409);
        var listed = send(admin,"GET",users+"?roleId="+roleId+"&templateId="+small+"&enabled=true&name=member&size=1",null,200);
        assertThat(listed.<Integer>read("$.data.total")).isEqualTo(1);
        var details = send(admin,"GET",users+"/detail?accountId="+user.id(),null,200);
        assertThat(details.<List<String>>read("$.data.permissions")).containsExactlyInAnyOrder("open:search","kb:list");
        assertThat(details.<Integer>read("$.data.limits.libraries")).isEqualTo(1);
        send(member,"POST",KB,Map.of("name","无权创建"),403);
        send(admin,"DELETE",roles+"?roleId="+roleId,null,409);
        send(admin,"DELETE",templates+"?templateId="+small,null,409);
        edit.put("policyVersion",2);
        edit.put("deny", List.of());
        send(admin,"PUT",users,edit,200);
        send(member,"POST",KB,Map.of("name","首次创建"),201);
        send(member,"POST",KB,Map.of("name","额度耗尽"),409);
        edit.put("policyVersion",3);
        edit.put("roleIds",roleIds);
        edit.put("templateId",templateId);
        edit.put("enabled",false);
        send(admin,"PUT",users,edit,200);
        send(member,"GET",personal,null,401);
        send(null,"POST","/api/auth/login",user.credentials(),403);
        send(admin,"DELETE",roles+"?roleId="+roleId,null,200);
        send(admin,"DELETE",templates+"?templateId="+small,null,200);
        assertThat(send(admin,"GET","/api/admin/logs?target="+user.id(),null,200)
                .<Integer>read("$.data.total")).isGreaterThanOrEqualTo(3);
        send(admin,"POST","/api/admin/reconcile",null,200);
        send(admin,"GET","/api/admin/monitor",null,200);
    }

    @Test
    void releasesBothAccountAndGlobalSlotsOnFailure(@Autowired WorkloadService workload) throws Exception {
        var a = register("busy_owner").id();
        var b = register("free_owner").id();
        db.update("UPDATE sys_account_quota SET overrides=jsonb_build_object('searchConcurrency',1) WHERE account_id=?",a);
        assertThatThrownBy(() -> workload.search(a, () -> {
            assertThat(workload.usage(a).get("searchConcurrency")).isEqualTo(1L);
            assertThatThrownBy(() -> workload.search(a,() -> 0)).isInstanceOf(ApiException.class);
            assertThat(workload.search(b, () -> 1)).isOne();
            throw new IllegalStateException("模拟检索失败");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(workload.usage(a).get("searchConcurrency")).isZero();
        workload.manual(a, () -> {
            assertThatThrownBy(() -> workload.manual(a,() -> 0)).isInstanceOf(ApiException.class);
            return 1;
        });
        assertThat(workload.usage(a).get("indexConcurrency")).isZero();
        assertThat(workload.monitor().activeSearches()).isZero();
    }

    private void permission(Owner owner, String permission, boolean allowed) {
        db.update("""
                INSERT INTO sys_account_permission(account_id,permission,allowed) VALUES (?,?,?)
                ON CONFLICT(account_id,permission) DO UPDATE SET allowed=EXCLUDED.allowed
                """, owner.id(), permission, allowed);
    }

    private Owner register(String name) throws Exception {
        var credentials = Map.of("username", name, "password", "test-password-123");
        var body = send(null, "POST", "/api/auth/register", credentials, 201);
        return new Owner(UUID.fromString(body.read("$.data.id")), credentials);
    }

    private Credential login(Owner owner) throws Exception {
        var result = send(null, "POST", "/api/auth/login", owner.credentials(), 200);
        return new Credential(null, result.read("$.data.accessToken"));
    }

    private Credential application(Credential token, String id) throws Exception {
        var result = send(token, "POST", APPS, Map.of("name", "只读测试", "knowledgeBaseIds", List.of(id)), 201);
        return new Credential(result.read("$.data.application.appId"), result.read("$.data.appKey"));
    }

    private DocumentContext send(Credential auth, String method, String path, Object data, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
        if (auth != null && auth.id() == null) {
            request.header("Authorization", "Bearer " + auth.token());
        } else if (auth != null) {
            request.header("X-App-Id", auth.id()).header("X-App-Key", auth.token());
        }
        var body = data == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JsonPath.parse(data).jsonString());
        var response = CLIENT.send(request.header("Content-Type", "application/json").method(method, body).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(expected);
        return JsonPath.parse(response.body());
    }

    private record Owner(UUID id, Map<String, String> credentials) {}
    private record Credential(String id, String token) {}
}
