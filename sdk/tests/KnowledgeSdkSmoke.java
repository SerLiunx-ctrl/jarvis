import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 在隔离测试应用中验证知识库列表、检索、原文定位和 Excel 求和。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public class KnowledgeSdkSmoke {

    /** 读取环境变量指定的测试库和表格文档，核对检索来源及金额合计。 */
    public static void main(String[] args) throws Exception {
        UUID library = UUID.fromString(System.getenv("JARVIS_TEST_LIBRARY"));
        UUID document = UUID.fromString(System.getenv("JARVIS_TEST_TABLE"));
        var input = Map.of("knowledgeBaseIds", List.of(library), "question", "金额",
                "strategy", Map.of("mode", "KEYWORD"), "filters", Map.of("documentIds", List.of(document)));
        try (var client = Jarvis.fromEnv()) {
            check(!client.listKnowledgeBases(1, 20).path("records").isEmpty());
            var hits = client.search(input).path("records");
            check(!hits.isEmpty());
            var hit = hits.get(0);
            check(library.toString().equals(hit.path("knowledgeBaseId").asString()));
            check(document.toString().equals(hit.path("documentId").asString()));
            UUID chunk = UUID.fromString(hit.path("chunkId").asString());
            var chunks = client.getChunkContext(library, document, chunk, 0).path("chunks");
            check(chunks.size() == 1 && chunk.toString().equals(chunks.get(0).path("id").asString()));
            var table = client.queryTable(Map.of("knowledgeBaseId", library, "documentId", document,
                    "aggregate", "SUM", "metric", "金额"));
            check(table.path("summary").path("total").path("value").asDouble() == 37.5);
        }
    }

    private static void check(boolean success) {
        if (!success) throw new AssertionError("开放接口响应与测试数据不一致");
    }
}
