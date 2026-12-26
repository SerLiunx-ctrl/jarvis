package com.serliunx.langchain.knowledge.controller;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexer;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationContext;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import java.awt.image.BufferedImage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import static java.nio.charset.StandardCharsets.UTF_8;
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

/**
 * 使用隔离的模型服务、数据库模式和 Redis，校验管理、索引、重排与图像处理链路。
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
class ModelDirectoryHttpTest {
    private static final String URL = System.getenv("JARVIS_TEST_DB_URL");
    private static final String USER = System.getenv("JARVIS_TEST_DB_USER");
    private static final String PASSWORD = System.getenv("JARVIS_TEST_DB_PASSWORD");
    private static final String SCHEMA = "models_" + UUID.randomUUID().toString().replace("-", "");
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final String KB = "/api/knowledge-bases";
    private static final String MODELS = "/api/admin/models";
    private static final String CONFIG = "/api/models/settings";
    private static final String SECRET = UUID.randomUUID().toString();
    private static HttpServer server;
    private static String endpoint;
    private static final List<String> INPUTS = new CopyOnWriteArrayList<>();

    @TempDir
    static Path directory;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate db;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) throws IOException {
        server = stub();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
        props.add("jarvis.knowledge.document-storage-path", () -> directory.toString());
        props.add("jarvis.models.master-key", () -> Base64.getEncoder().encodeToString(SECRET.substring(0,32).getBytes(UTF_8)));
        props.add("jarvis.knowledge.embedding.base-url", () -> endpoint);
        props.add("jarvis.knowledge.embedding.model", () -> "test-vector");
        props.add("jarvis.knowledge.embedding.dimensions", () -> 3);
        props.add("jarvis.knowledge.search-cache.key-prefix", () -> "test:" + SCHEMA + ":search:");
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
        if (server != null) server.stop(0);
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private static HttpServer stub() throws IOException {
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        http.createContext("/", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(),UTF_8);
                String route = exchange.getRequestURI().getPath();
                if (route.equals("/v1/rerank") && !("Bearer "+SECRET).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401,-1);
                    return;
                }
                Object result = switch (route) {
                    case "/api/tags" -> Map.of("models",List.of(Map.of("name","test-vector")));
                    case "/api/embed" -> {
                        List<String> texts = JsonPath.read(body,"$.input");
                        INPUTS.addAll(texts);
                        yield Map.of("embeddings",texts.stream()
                                .map(t->t.contains("节点")?List.of(0,1,0):List.of(1,0,0)).toList());
                    }
                    case "/v1/rerank" -> {
                        List<String> passages = JsonPath.read(body,"$.documents");
                        var results = new ArrayList<Map<String,Number>>();
                        for (int i=passages.size()-1;i>=0;i--) {
                            results.add(Map.of("index",i,"relevance_score",passages.get(i).contains("节点")?0.98:0.2));
                        }
                        yield Map.of("results",results);
                    }
                    case "/api/chat" -> {
                        String model = JsonPath.read(body,"$.model");
                        String content = switch (model) {
                            case "test-chat" -> "[\"节点故障\",\"节点故障\",\"检查存储服务\"]";
                            case "test-vision" -> body.contains("\"images\"") ? "服务器架构图" : "";
                            case "test-ocr" -> body.contains("\"images\"") ? "工单2026" : "";
                            default -> "";
                        };
                        yield Map.of("message",Map.of("content",content));
                    }
                    default -> Map.of("error","请求未匹配");
                };
                byte[] bytes = JsonPath.parse(result).jsonString().getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        http.start();
        return http;
    }

    @Test
    void managesModelsIndexesAndSearchesWithIsolatedServices(@Autowired ApplicationContext context) throws Exception {
        var member = login(register("model_member"));
        var operator = register("model_owner");
        var admin = login(operator);
        send(member,"GET",MODELS,null,403);
        db.update("INSERT INTO sys_account_role SELECT ?,id FROM sys_role WHERE code='SUPER_ADMIN'",operator.id());
        String discover = MODELS+"/discover";
        send(admin,"POST",discover,Map.of("endpoint","https://invalid.example.org"),400);
        assertThat(send(admin,"POST",discover,Map.of(),200).<List<String>>read("$.data")).containsExactly("test-vector");
        String embedding = create(admin,"EMBEDDING","test-vector");
        String chat = create(admin,"CHAT","test-chat");
        String rank = create(admin,"RERANK","test-rank");
        String vision = create(admin,"VISION","test-vision");
        String ocr = create(admin,"OCR","test-ocr");
        var management = send(admin,"GET",MODELS+"?kind=RERANK&size=1",null,200);
        assertThat(management.<Boolean>read("$.data.records[0].hasKey")).isTrue();
        assertThat(management.jsonString()).doesNotContain(SECRET);
        assertThat(db.queryForObject("SELECT secret FROM knowledge_model WHERE id=?",String.class,UUID.fromString(rank)))
                .isNotBlank().doesNotContain(SECRET);
        assertThat(send(member,"GET","/api/models",null,200).jsonString()).doesNotContain(SECRET,"endpoint","hasKey");
        String base = send(admin,"POST",KB,Map.of("name","智能索引测试","embeddingProvider","ollama",
                "embeddingModel","test-vector","embeddingDimensions",3,"chunkSizeCharacters",120,"chunkOverlapCharacters",0),201)
                .read("$.data.id");
        send(member,"GET",CONFIG+"?knowledgeBaseId="+base,null,404);
        send(admin,"PUT",CONFIG,Map.of("knowledgeBaseId",base,"chatModelId",embedding),400);
        send(admin,"PUT",CONFIG,Map.of("knowledgeBaseId",base,"chatModelId",chat,"visionModelId",vision,
                "ocrModelId",ocr,"rerankModelId",rank,"incremental",true,"rewrite",true,"semantic",true,
                "semanticThreshold",0.6,"parentChildren",3),200);
        send(admin,"DELETE",MODELS+"?modelId="+chat,null,409);
        String first = "数据库服务启用自动备份并且定期校验备份文件的完整性。";
        String second = "存储节点发生故障时，请检查数据库日志。";
        var preview = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+KB+"/documents/preview?smart=true"))
                .header("Authorization","Bearer "+admin.token());
        var sample = CLIENT.send(multipartDocumentUpload(preview,base,"demo.txt","text/plain",
                (first+second).getBytes(UTF_8),null,null),HttpResponse.BodyHandlers.ofString());
        assertThat(sample.statusCode()).as(sample.body()).isEqualTo(200);
        assertThat(JsonPath.parse(sample.body()).<Integer>read("$.data.total")).isEqualTo(2);
        assertThat(db.queryForObject("SELECT count(*) FROM knowledge_document WHERE knowledge_base_id=?",Integer.class,
                UUID.fromString(base))).isZero();
        var doc = file(admin,base,null,"demo.txt","text/plain",(first+second).getBytes(UTF_8));
        String documentId = doc.read("$.data.id");
        index(context,admin,base,documentId);
        assertThat(countChunks(documentId)).isEqualTo(2);
        var hits = send(admin,"POST",KB+"/search",Map.of("question","如何检查服务","knowledgeBaseIds",List.of(base),"topK",2),200);
        assertThat(hits.<List<String>>read("$.data.trace[*].channel")).contains("REWRITE","RERANK","CONTEXT");
        assertThat(hits.<List<String>>read("$.data.trace[0].queries")).containsExactly("节点故障","检查存储服务");
        assertThat(hits.<String>read("$.data.records[0].content")).contains("节点");
        assertThat(hits.<String>read("$.data.records[0].context[0].content")).contains("备份");
        send(admin,"PUT",CONFIG,Map.of("knowledgeBaseId",base,"visionModelId",vision,
                "ocrModelId",ocr,"incremental",true,"semanticThreshold",0.6),200);

        var mutable = file(admin,base,null,"update.txt","text/plain",(first.repeat(7)+"变更前").getBytes(UTF_8));
        String ref = mutable.read("$.data.id");
        index(context,admin,base,ref);
        assertThat(countChunks(ref)).isGreaterThan(1);
        INPUTS.clear();
        file(admin,null,mutable.read("$.data.fileId"),"update.txt","text/plain",(first.repeat(7)+"变更后").getBytes(UTF_8));
        index(context,admin,base,ref);
        assertThat(INPUTS).hasSize(1).first().asString().contains("变更后");

        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB),"png",bytes);
        String image = file(admin,base,null,"demo.png","image/png",bytes.toByteArray()).read("$.data.id");
        index(context,admin,base,image);
        String text = db.queryForObject("SELECT content FROM knowledge_document_chunk WHERE document_id=?",
                String.class,UUID.fromString(image));
        assertThat(text).contains("工单2026","服务器架构图");
        var officeBytes = new ByteArrayOutputStream();
        try (var word = new XWPFDocument()) {
            word.createParagraph().createRun().setText("工作手册");
            word.addPictureData(bytes.toByteArray(),XWPFDocument.PICTURE_TYPE_PNG);
            word.write(officeBytes);
        }
        String word = file(admin,base,null,"manual.docx","application/octet-stream",officeBytes.toByteArray()).read("$.data.id");
        index(context,admin,base,word);
        assertThat(db.queryForObject("SELECT content FROM knowledge_document_chunk WHERE document_id=? AND heading_path='内嵌图片 1'",
                String.class,UUID.fromString(word))).contains("服务器架构图");

        var pdfBytes = new ByteArrayOutputStream();
        try (var pdf = new PDDocument()) {
            var page = new PDPage();
            pdf.addPage(page);
            var graphic = LosslessFactory.createFromImage(pdf, new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB));
            try (var drawing = new PDPageContentStream(pdf,page)) {
                drawing.drawImage(graphic,10,10);
            }
            pdf.save(pdfBytes);
        }
        String pdf = file(admin,base,null,"scan.pdf","application/pdf",pdfBytes.toByteArray()).read("$.data.id");
        index(context,admin,base,pdf);
        assertThat(db.queryForObject("SELECT content FROM knowledge_document_chunk WHERE document_id=? AND page_number=1",
                String.class,UUID.fromString(pdf))).contains("服务器架构图","工单2026");
        var logs = send(admin,"GET",MODELS+"/calls?modelId="+rank,null,200);
        assertThat(logs.<Number>read("$.data.records[0].amount").doubleValue()).isPositive();
        assertThat(logs.jsonString()).doesNotContain("数据库服务","节点",SECRET);
        send(admin,"DELETE",MODELS+"?modelId="+rank,null,200);
    }

    @Test
    void releasesReservationsWhenRestoringAnEarlierFileInsideRepeatableRead(@Autowired ApplicationContext context) throws Exception {
        var owner = register("snapshot_restore");
        var session = login(owner);
        db.update("INSERT INTO sys_account_role SELECT ?,id FROM sys_role WHERE code='SUPER_ADMIN'",owner.id());
        String base = send(session,"POST",KB,Map.of("name","快照计量测试"),201).read("$.data.id");
        var document = file(session,base,null,"original.txt","text/plain","第一版原件".getBytes(UTF_8));
        String documentId = document.read("$.data.id");
        String fileId = document.read("$.data.fileId");
        index(context,session,base,documentId);
        String versions = "/api/library-versions";
        String version = send(session,"POST",versions,Map.of("knowledgeBaseId",base,"label","第一版"),200).read("$.data.id");
        file(session,null,fileId,"original.txt","text/plain","替换为第二版原件".getBytes(UTF_8));
        index(context,session,base,documentId);
        String revision = send(session,"GET",versions+"/diff?knowledgeBaseId="+base+"&versionId="+version,null,200)
                .read("$.data.revision");
        send(session,"POST",versions+"/apply",Map.of("knowledgeBaseId",base,"versionId",version,
                "revision",revision,"publish",false),200);
        assertThat(db.queryForObject("SELECT count(*) FROM knowledge_file WHERE owner_account_id=?",
                Integer.class,owner.id())).isEqualTo(2);
        assertThat(db.queryForObject("SELECT count(*) FROM sys_upload_reservation WHERE account_id=?",
                Integer.class,owner.id())).isZero();
        assertThat(db.queryForList("""
                SELECT actual.quota_key FROM sys_quota_actual(?) actual
                LEFT JOIN sys_account_usage u ON u.quota_key=actual.quota_key AND u.account_id=?
                WHERE actual.used <> coalesce(u.used,0)
                """,String.class,owner.id(),owner.id())).isEmpty();
    }

    private String create(Credential admin,String kind,String name) throws Exception {
        var data = new LinkedHashMap<String,Object>();
        data.put("kind",kind);
        data.put("provider",kind.equals("RERANK")?"openai-compatible":"ollama");
        data.put("name",name);
        if (kind.equals("RERANK")) {
            data.put("endpoint",endpoint);
            data.put("apiKey",SECRET);
        }
        if (kind.equals("EMBEDDING")) data.put("dimensions",3);
        data.put("timeoutSeconds",10);
        data.put("concurrency",1);
        data.put("unitPrice",0.02);
        data.put("enabled",true);
        var result = send(admin,"POST",MODELS,data,200);
        String id = result.read("$.data.model.id");
        assertThat(result.jsonString()).doesNotContain(SECRET);
        if (kind.equals("RERANK")) {
            data.put("id",id);
            data.remove("apiKey");
            data.put("endpoint",endpoint+"/gateway");
            send(admin,"PUT",MODELS,data,400);
            data.put("endpoint",endpoint);
            data.put("enabled",false);
            send(admin,"PUT",MODELS,data,200);
            send(admin,"POST",MODELS+"/health",Map.of("modelId",id),400);
            data.put("enabled",true);
            send(admin,"PUT",MODELS,data,200);
        }
        var check = send(admin,"POST",MODELS+"/health",Map.of("modelId",id),200);
        assertThat(check.<Boolean>read("$.data.healthy")).as("检查模型 "+name).isTrue();
        return id;
    }

    private int countChunks(String id) {
        return db.queryForObject("SELECT count(*) FROM knowledge_document_chunk WHERE document_id=?",
                Integer.class,UUID.fromString(id));
    }

    private void index(ApplicationContext context, Credential token, String base,String document) throws Exception {
        var indexer = (KnowledgeDocumentIndexer) context.getAutowireCapableBeanFactory()
                .autowire(KnowledgeDocumentIndexer.class, AutowireCapableBeanFactory.AUTOWIRE_CONSTRUCTOR,false);
        indexer.poll();
        var detail = send(token,"GET",KB+"/documents/detail?knowledgeBaseId="+base+"&documentId="+document,null,200);
        assertThat(detail.<String>read("$.data.status")).as(detail.jsonString()).isEqualTo("READY");
    }

    private DocumentContext file(Credential token,String base,String fileId,String name,String type,byte[] content) throws Exception {
        String path = fileId == null ? KB+"/documents" : "/api/files/replace?fileId="+fileId;
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path))
                .header("Authorization","Bearer "+token.token()).timeout(Duration.ofSeconds(15));
        var response = CLIENT.send(multipartDocumentUpload(request,base,name,type,content,null,null),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(fileId == null ? 201 : 200);
        return JsonPath.parse(response.body());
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
        if (auth != null) request.header("Authorization", "Bearer " + auth.token());
        var body = data == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JsonPath.parse(data).jsonString());
        var response = CLIENT.send(request.header("Content-Type", "application/json").method(method, body).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s %s", method, path, response.body()).isEqualTo(expected);
        return JsonPath.parse(response.body());
    }

    private record Owner(UUID id, Map<String, String> credentials) {}
    private record Credential(String token) {}
}
