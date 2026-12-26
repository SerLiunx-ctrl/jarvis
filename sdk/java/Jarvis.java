import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static java.net.http.HttpRequest.BodyPublishers;

/**
 * 使用 JDK 25 HttpClient 和 Jackson 3 访问 Jarvis 知识库，返回响应中的 data 节点。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class Jarvis implements AutoCloseable {

    private final HttpClient client;
    private final ObjectMapper json = new ObjectMapper();
    private final String endpoint;
    private final String appId;
    private final String appKey;

    /** 创建不跟随重定向的客户端，非本机连接须使用 HTTPS。 */
    public Jarvis(URI base, UUID appId, String appKey) {
        boolean local = "http".equals(base.getScheme()) && base.getHost() != null
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost());
        if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !local && !"https".equals(base.getScheme())) {
            throw new IllegalArgumentException("请提供 HTTPS 服务地址，本机调试可用 HTTP");
        }
        this.endpoint = base.toString().replaceFirst("/+$", "") + "/api/open/v1/knowledge-bases";
        this.appId = appId.toString();
        this.appKey = Objects.requireNonNull(appKey);
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).build();
    }

    /** 读取 JARVIS_BASE_URL、JARVIS_APP_ID、JARVIS_APP_KEY 创建客户端。 */
    public static Jarvis fromEnv() {
        return new Jarvis(URI.create(environment("JARVIS_BASE_URL")), UUID.fromString(environment("JARVIS_APP_ID")),
                environment("JARVIS_APP_KEY"));
    }

    /** 返回授权范围内的知识库分页。 */
    public JsonNode listKnowledgeBases(int page, int size) throws IOException, InterruptedException {
        return get("?page=" + page + "&size=" + size);
    }

    /** 读取指定知识库的详情及索引配置。 */
    public JsonNode getKnowledgeBase(UUID library) throws IOException, InterruptedException {
        return get("/detail?knowledgeBaseId=" + library);
    }

    /** 创建知识库，参数至少包含 name。 */
    public JsonNode createKnowledgeBase(Map<String, ?> settings) throws IOException, InterruptedException {
        return write("POST", "", settings);
    }

    /** 更新指定库的名称或索引配置。 */
    public JsonNode updateKnowledgeBase(UUID library, Map<String, ?> settings) throws IOException, InterruptedException {
        var fields = new java.util.HashMap<String, Object>(settings);
        fields.put("knowledgeBaseId", library);
        return write("PUT", "", fields);
    }

    /** 删除知识库及引用，保留账号文件。 */
    public void deleteKnowledgeBase(UUID library) throws IOException, InterruptedException {
        send(request("?knowledgeBaseId=" + library).DELETE());
    }

    /** 分页查询库内文档的索引状态。 */
    public JsonNode listDocuments(UUID library, int page, int size) throws IOException, InterruptedException {
        return get("/documents?knowledgeBaseId=" + library + "&page=" + page + "&size=" + size);
    }

    /** 读取指定文档的索引状态与进度。 */
    public JsonNode getDocument(UUID library, UUID document) throws IOException, InterruptedException {
        return get("/documents/detail" + query(library, document));
    }

    /** 对已完成或失败的文档提交索引重建，返回排队状态。 */
    public JsonNode reindex(UUID library, UUID document) throws IOException, InterruptedException {
        return write("POST", "/documents/reindex", Map.of("knowledgeBaseId", library, "documentId", document));
    }

    /** 从库内移除指定文档引用及其切片。 */
    public void deleteDocument(UUID library, UUID document) throws IOException, InterruptedException {
        send(request("/documents" + query(library, document)).DELETE());
    }

    /** 分页读取指定文档的已发布切片。 */
    public JsonNode listChunks(UUID library, UUID document, int page, int size) throws IOException, InterruptedException {
        return get("/documents/chunks" + query(library, document) + "&page=" + page + "&size=" + size);
    }

    /** 读取指定命中切片及前后各至多 window 条切片。 */
    public JsonNode getChunkContext(UUID library, UUID document, UUID chunk, int window)
            throws IOException, InterruptedException {
        return get("/documents/chunks/context" + query(library, document) + "&chunkId=" + chunk + "&window=" + window);
    }

    /** 在指定库中检索并返回至多 topK 条全局结果。 */
    public JsonNode search(List<UUID> libraries, String question, int topK) throws IOException, InterruptedException {
        return search(Map.of("knowledgeBaseIds", libraries, "question", question, "topK", topK));
    }

    /** 发送包含 strategy 和 filters 等可选参数的检索请求。 */
    public JsonNode search(Map<String, ?> query) throws IOException, InterruptedException {
        return write("POST", "/search", query);
    }

    /** 按顺序检索一至十个问题，返回结果数组。 */
    public JsonNode batch(List<? extends Map<String, ?>> queries) throws IOException, InterruptedException {
        return write("POST", "/search/batch", Map.of("queries", queries));
    }

    /** 在指定的 Excel 原表上筛选、统计或对照，参数须包含 knowledgeBaseId 和 documentId。 */
    public JsonNode queryTable(Map<String, ?> input) throws IOException, InterruptedException {
        return write("POST", "/tables/query", input);
    }

    /** 流式上传文档。幂等键和切片设置可传 null，重试时请复用原参数。 */
    public JsonNode upload(UUID library, Path file, String idempotencyKey, Integer chunkSize, Integer overlap)
            throws IOException, InterruptedException {
        return uploadFiles(library,List.of(file),idempotencyKey,chunkSize,overlap,false);
    }

    /** 提交 1 至 20 份文件进入异步索引队列，返回批次号与文档进度。 */
    public JsonNode importDocuments(UUID library, List<Path> files, Integer chunkSize, Integer overlap)
            throws IOException, InterruptedException {
        return uploadFiles(library,files,null,chunkSize,overlap,true);
    }

    /** 查询指定知识库和应用的导入批次。 */
    public JsonNode importProgress(UUID library, UUID importId) throws IOException, InterruptedException {
        return get("/documents/imports?knowledgeBaseId="+library+"&importId="+importId);
    }

    /** 查询当前进度或读取游标之后的增量事件。 */
    public JsonNode changes(UUID library, Long cursor, int size) throws IOException, InterruptedException {
        return get("/changes?knowledgeBaseId="+library+"&size="+size+(cursor==null?"":"&cursor="+cursor));
    }

    /** 查询索引健康状态；probe 指定是否额外调用一次向量模型。 */
    public JsonNode health(UUID library, boolean probe) throws IOException, InterruptedException {
        return get("/health?knowledgeBaseId="+library+"&probe="+probe);
    }

    private JsonNode uploadFiles(UUID library,List<Path> files,String key,Integer size,Integer overlap,boolean batch)
            throws IOException,InterruptedException {
        if (files.isEmpty() || files.size()>20) throw new IllegalArgumentException("请提供 1 至 20 个文件");
        String boundary="Jarvis-"+UUID.randomUUID();
        var fields=new StringBuilder();
        field(fields,boundary,"knowledgeBaseId",library);
        field(fields,boundary,"chunkSizeCharacters",size);
        field(fields,boundary,"chunkOverlapCharacters",overlap);
        var parts=new java.util.ArrayList<HttpRequest.BodyPublisher>();
        parts.add(BodyPublishers.ofString(fields.toString()));
        for (var file:files) {
            String filename=file.getFileName().toString();
            if (filename.chars().anyMatch(c -> c<32 || c=='"' || c=='\\')) {
                throw new IllegalArgumentException("文件名包含不支持的字符");
            }
            parts.add(BodyPublishers.ofString("--"+boundary+"\r\nContent-Disposition: form-data; name=\""
                    +(batch?"files":"file")+"\"; filename=\""+filename+"\"\r\nContent-Type: application/octet-stream\r\n\r\n"));
            parts.add(BodyPublishers.ofFile(file));
            parts.add(BodyPublishers.ofString("\r\n"));
        }
        parts.add(BodyPublishers.ofString("--"+boundary+"--\r\n"));
        var builder=request(batch?"/documents/imports":"/documents").header("Content-Type","multipart/form-data; boundary="+boundary);
        if (key!=null) builder.header("Idempotency-Key",key);
        return send(builder.POST(BodyPublishers.concat(parts.toArray(HttpRequest.BodyPublisher[]::new))));
    }

    private static void field(StringBuilder head, String boundary, String field, Object value) {
        if (value != null) {
            head.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"")
                    .append(field).append("\"\r\n\r\n").append(value).append("\r\n");
        }
    }

    private static String environment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少环境变量 " + name);
        }
        return value;
    }

    private static String query(UUID library, UUID document) {
        return "?knowledgeBaseId=" + library + "&documentId=" + document;
    }

    private HttpRequest.Builder request(String suffix) {
        return HttpRequest.newBuilder(URI.create(endpoint + suffix)).timeout(Duration.ofSeconds(60))
                .header("X-App-Id", appId).header("X-App-Key", appKey).header("Accept", "application/json");
    }

    private JsonNode get(String suffix) throws IOException, InterruptedException {
        return send(request(suffix).GET());
    }

    private JsonNode write(String method, String suffix, Map<String, ?> body) throws IOException, InterruptedException {
        return send(request(suffix).header("Content-Type", "application/json")
                .method(method, BodyPublishers.ofByteArray(json.writeValueAsBytes(body))));
    }

    private JsonNode send(HttpRequest.Builder request) throws IOException, InterruptedException {
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        JsonNode body;
        try {
            body = json.readTree(response.body());
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new Failure(response.statusCode(), -1, "响应格式不正确");
        }
        int code = body.path("code").asInt(-1);
        if (response.statusCode() / 100 != 2 || code != 200 || !body.has("data")) {
            throw new Failure(response.statusCode(), code, body.path("message").asString("请求失败"));
        }
        return body.get("data");
    }

    /** 释放底层 HTTP 连接。 */
    @Override
    public void close() {
        client.close();
    }

    /** 表示 HTTP 或业务请求失败，缺少业务码时 code 为 -1。 */
    public static final class Failure extends IOException {
        public final int status;
        public final int code;

        Failure(int status, int code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
