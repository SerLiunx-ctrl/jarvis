package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.SequenceInputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 校验流式索引与随机读取共用的输入边界、异常释放和大文件兼容性。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class KnowledgeDocumentInputTest {

    @Test
    void closesBinaryTemporaryFilesEvenWhenParsingFails() throws IOException {
        byte[] bytes = "abc".getBytes(UTF_8);
        Path staged = KnowledgeDocumentInput.withFile(new ByteArrayInputStream(bytes), bytes.length, path -> {
            assertThat(path).hasBinaryContent(bytes);
            return path;
        });
        assertThat(staged).doesNotExist();
        assertThatThrownBy(() -> KnowledgeDocumentInput.withFile(new ByteArrayInputStream(bytes), 2, file -> file))
                .isInstanceOf(InvalidDocumentException.class).hasMessageContaining("大小超过");
        var failed = new AtomicReference<Path>();
        assertThatThrownBy(() -> KnowledgeDocumentInput.withFile(new ByteArrayInputStream(bytes), 3, path -> {
            failed.set(path);
            throw new InvalidDocumentException("无法解析");
        })).isInstanceOf(InvalidDocumentException.class);
        assertThat(failed.get()).doesNotExist();
    }

    @Test
    void streamsLargeUtf8TextAndRejectsInvalidInput() throws IOException {
        assertThat(KnowledgeDocumentInput.limit(DataSize.ofBytes(-1))).isEqualTo(200 * 1024 * 1024);
        var splitter = new KnowledgeDocumentChunker();
        byte[] blank = (" ".repeat(8191) + "\n").getBytes(UTF_8);
        var parts = IntStream.range(0, 2560).mapToObj(index -> new ByteArrayInputStream(blank)).toList();
        var tail = new ByteArrayInputStream("结尾".getBytes(UTF_8));
        try (var content = new SequenceInputStream(new SequenceInputStream(Collections.enumeration(parts)), tail)) {
            var result = splitter.split(content, "TXT", 21 * 1024 * 1024, 500, 0, 10);
            assertThat(result).singleElement().extracting(KnowledgeDocumentChunker.TextChunk::content).isEqualTo("结尾");
        }
        assertThatThrownBy(() -> splitter.split(new ByteArrayInputStream(blank), "TXT", 8191, 100, 0, 1))
                .isInstanceOf(InvalidDocumentException.class).hasMessageContaining("大小超过");
        assertThatThrownBy(() -> splitter.split(new ByteArrayInputStream(new byte[]{(byte) 0xc0}), "TXT", 1, 100, 0, 1))
                .isInstanceOf(InvalidDocumentException.class).hasMessageContaining("UTF-8");
        assertThatThrownBy(() -> splitter.split(new ByteArrayInputStream(new byte[]{0}), "MARKDOWN", 1, 100, 0, 1))
                .isInstanceOf(InvalidDocumentException.class).hasMessageContaining("空字符");
        var text = "\uFEFF文档".getBytes(UTF_8);
        assertThat(splitter.split(new ByteArrayInputStream(text), "TXT", text.length, 100, 0, 1))
                .singleElement().extracting(KnowledgeDocumentChunker.TextChunk::content).isEqualTo("文档");
    }
}
