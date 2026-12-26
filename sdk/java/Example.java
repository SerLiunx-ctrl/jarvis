import java.util.List;
import java.util.UUID;

/**
 * 使用第一个授权知识库检索并读取原文。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public class Example {

    /** 从环境变量初始化客户端，调用检索与切片上下文接口。 */
    public static void main(String[] args) throws Exception {
        try (var client = Jarvis.fromEnv()) {
            var libraries = client.listKnowledgeBases(1, 20).get("records");
            if (libraries.isEmpty()) {
                System.out.println("尚无可用的已授权知识库。");
                return;
            }
            var library = UUID.fromString(libraries.get(0).get("id").asString());
            var hits = client.search(List.of(library), "如何配置通知？", 3).get("records");
            for (var hit : hits) {
                System.out.println(hit.get("fileName").asString() + " " + hit.get("content").asString());
            }
            if (!hits.isEmpty()) {
                var first = hits.get(0);
                System.out.println(client.getChunkContext(library, UUID.fromString(first.get("documentId").asString()),
                        UUID.fromString(first.get("chunkId").asString()), 2).get("chunks"));
            }
        }
    }
}
