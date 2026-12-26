package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.FileRevision;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 使用独立 PostgreSQL 模式验证账号配额的跨请求并发、事务回滚、级联释放与纠偏。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@SpringBootTest(properties = {"jarvis.s3.enabled=false", "jarvis.knowledge.document-storage-bucket=",
        "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.connection-timeout=5000",
        "jarvis.knowledge.index.enabled=false"})
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_REDIS_URL", matches = "rediss?://.+")
class ResourceUsageTest {

    private static final String SCHEMA = "jarvis_quota_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("JARVIS_TEST_DB_URL");
    private static final String USER = System.getenv("JARVIS_TEST_DB_USER");
    private static final String PASSWORD = System.getenv("JARVIS_TEST_DB_PASSWORD");
    @TempDir static Path storage;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.url", () -> URL);
        properties.add("spring.flyway.user", () -> USER);
        properties.add("spring.flyway.password", () -> PASSWORD);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.create-schemas", () -> true);
        properties.add("spring.data.redis.url", () -> System.getenv("JARVIS_TEST_REDIS_URL"));
        properties.add("jarvis.security.session.key-prefix", () -> "jarvis:test:session:" + SCHEMA + ":");
        properties.add("jarvis.knowledge.document-storage-path", () -> storage.toString());
    }

    @AfterAll
    static void cleanSchema() throws SQLException {
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate transactions;
    @Autowired ResourceUsageService quotas;
    @Autowired KnowledgeFileService files;
    @Autowired ApplicationCallService calls;
    UUID account;

    @BeforeEach
    void createOwner() {
        account = db.queryForObject("INSERT INTO account(username,password_hash) VALUES (?, 'unused') RETURNING id",
                UUID.class, UUID.randomUUID().toString());
    }

    @Test
    void enforcesStorageOncePerObjectAndReleasesReservations() {
        limits("""
                {"files":2,"fileBytes":5,"storageBytes":8}
                """);
        rejected(ResourceQuotaCode.FILE_BYTES, () -> upload(6));
        assertThatThrownBy(() -> files.upload(account, "a.txt", 4, text(3))).isInstanceOf(ApiException.class);
        assertThat(quotas.usage(account)).containsEntry("reservedFiles", 0L).containsEntry("reservedStorageBytes", 0L);
        UUID id = upload(3);
        files.replace(account, id, "a.txt", 5, text(5));
        files.restore(account, new FileRevision.Restore(id, 1));
        files.restore(account, new FileRevision.Restore(id, 2));
        assertThat(quotas.usage(account)).containsEntry("files", 1L).containsEntry("storageBytes", 8L);
        rejected(ResourceQuotaCode.STORAGE, () -> upload(1));
        db.update("UPDATE sys_account_usage SET used=1 WHERE account_id=? AND quota_key='storageBytes'", account);
        quotas.reconcile();
        assertThat(quotas.usage(account)).containsEntry("storageBytes", 8L);
        assertThat(db.queryForObject("SELECT actual_used FROM sys_quota_reconciliation WHERE account_id=?",
                Long.class, account)).isEqualTo(8);
        files.delete(account, id);
        assertThat(quotas.usage(account)).containsEntry("files", 0L).containsEntry("storageBytes", 0L);
    }

    @Test
    void handlesParallelAdmissionAndRestoresUsageOnRollback() throws Exception {
        limits("""
                {"files":2,"libraries":2,"dailySearches":3}
                """);
        assertThat(countAccepted(ResourceQuotaCode.FILES, () -> upload(1))).isEqualTo(2);
        assertThat(countAccepted(ResourceQuotaCode.LIBRARIES, this::library)).isEqualTo(2);
        assertThat(countAccepted(ResourceQuotaCode.SEARCHES, () -> quotas.search(account))).isEqualTo(3);
        assertThat(quotas.usage(account)).containsEntry("libraries", 2L).containsEntry("files", 2L)
                .containsEntry("reservedFiles", 0L).containsEntry("dailySearches", 3L);
        limits("""
                {"files":3}
                """);
        transactions.executeWithoutResult(status -> {
            upload(1);
            status.setRollbackOnly();
        });
        assertThat(quotas.usage(account)).containsEntry("files", 2L).containsEntry("reservedStorageBytes", 0L);
    }

    @Test
    void chargesDocumentAndRebuildAndReleasesAfterCascade() {
        limits("""
                {"pendingTasks":1,"chunks":3}
                """);
        UUID kb = library();
        UUID id = upload(1);
        UUID document = db.queryForObject("""
                INSERT INTO knowledge_document(knowledge_base_id,file_id,file_name,format,size_bytes)
                VALUES (?,?,'a.txt','TXT',1) RETURNING id
                """, UUID.class, kb, id);
        Runnable queue = () -> db.update("""
                INSERT INTO knowledge_rebuild(knowledge_base_id,revision,provider,model,dimensions,
                    chunk_size,chunk_overlap,reset_chunking,total) VALUES (?,gen_random_uuid(),'ollama','b',2,100,0,false,1)
                """, kb);
        rejected(ResourceQuotaCode.TASKS, queue);
        db.update("UPDATE knowledge_document SET status='PROCESSING' WHERE id=?", document);
        rejected(ResourceQuotaCode.CHUNKS, () -> db.update(
                "UPDATE knowledge_document SET status='READY',chunk_count=4 WHERE id=?", document));
        assertThat(quotas.usage(account)).containsEntry("pendingTasks", 1L).containsEntry("chunks", 0L);
        db.update("UPDATE knowledge_document SET status='READY',chunk_count=3 WHERE id=?", document);
        queue.run();
        assertThat(quotas.usage(account)).containsEntry("pendingTasks", 1L).containsEntry("chunks", 3L);
        db.update("DELETE FROM knowledge_base WHERE id=?", kb);
        assertThat(quotas.usage(account)).containsEntry("pendingTasks", 0L).containsEntry("chunks", 0L)
                .containsEntry("libraries", 0L).containsEntry("storageBytes", 1L);
    }

    @Test
    void sharesApplicationWindowsAndDoesNotSpendOtherLimitsWhenRejected() {
        limits("""
                {"openPerMinute":3,"openDaily":2,"applications":2,"sources":0}
                """);
        var first = application(1);
        var second = application(0);
        rejected(ResourceQuotaCode.APPLICATIONS, () -> application(0));
        rejected(ResourceQuotaCode.SOURCES, () -> db.update("""
                INSERT INTO knowledge_data_source(owner_account_id,name,source_type,location,interval_minutes)
                VALUES (?,'source','WEB','https://test.invalid/',0)
                """, account));
        assertThat(calls.accept(first)).isTrue();
        assertThat(calls.accept(first)).isFalse();
        assertThat(calls.accept(second)).isTrue();
        assertThat(calls.accept(second)).isFalse();
        assertThat(quotas.usage(account)).containsEntry("openPerMinute", 2L).containsEntry("openDaily", 2L);
        db.update("UPDATE sys_quota_window SET window_start=window_start-interval '1 day' WHERE account_id=?", account);
        assertThat(quotas.usage(account)).containsEntry("openDaily", 0L);
        assertThat(calls.accept(second)).isTrue();
        assertThat(quotas.usage(account)).containsEntry("openDaily", 1L);
    }

    @Test
    void chargesOcrOnlyWhenPermitted() {
        limits("""
                {"dailyOcrPages":1,"dailySearches":0}
                """);
        db.update("INSERT INTO sys_account_permission VALUES (?, 'document:ocr', false)", account);
        assertThatThrownBy(() -> quotas.ocrPage(account)).isInstanceOf(ApiException.class);
        assertThat(quotas.usage(account)).containsEntry("dailyOcrPages", 0L);
        db.update("UPDATE sys_account_permission SET allowed=true WHERE account_id=?", account);
        quotas.ocrPage(account);
        rejected(ResourceQuotaCode.OCR, () -> quotas.ocrPage(account));
        rejected(ResourceQuotaCode.SEARCHES, () -> quotas.search(account));
    }

    private void limits(String overrides) {
        db.update("UPDATE sys_account_quota SET overrides=?::jsonb WHERE account_id=?", overrides, account);
    }

    private UUID library() {
        return db.queryForObject("INSERT INTO knowledge_base(owner_account_id, name) VALUES (?, 'kb') RETURNING id",
                UUID.class, account);
    }

    private ApplicationPrincipal application(int rpm) {
        UUID appId = db.queryForObject("""
                INSERT INTO knowledge_application(owner_account_id,name,app_key_digest)
                VALUES (?, 'app', decode(repeat('ab',32),'hex')) RETURNING id
                """, UUID.class, account);
        return new ApplicationPrincipal(appId, account, rpm, 0, new ApplicationPrincipal.Invocation());
    }

    private UUID upload(int bytes) {
        return files.upload(account, "a.txt", bytes, text(bytes)).id();
    }

    private static ByteArrayInputStream text(int bytes) {
        return new ByteArrayInputStream("x".repeat(bytes).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static int countAccepted(ResourceQuotaCode expected, Runnable action) throws Exception {
        try (var executor = Executors.newFixedThreadPool(4)) {
            Callable<Integer> attempt = () -> {
                try {
                    action.run();
                    return 1;
                } catch (RuntimeException ex) {
                    assertThat(ResourceQuotaCode.detect(ex)).isNotNull()
                            .extracting(ApiException::apiCode).isEqualTo(expected);
                    return 0;
                }
            };
            int total = 0;
            for (var future : executor.invokeAll(java.util.Collections.nCopies(8, attempt))) {
                total += future.get();
            }
            return total;
        }
    }

    private static void rejected(ResourceQuotaCode code, Runnable action) {
        assertThatThrownBy(action::run).satisfies(error ->
                assertThat(ResourceQuotaCode.detect(error)).isNotNull().extracting(ApiException::apiCode).isEqualTo(code));
    }
}
