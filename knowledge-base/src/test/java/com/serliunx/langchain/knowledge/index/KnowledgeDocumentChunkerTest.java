package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证普通文本和 Markdown 切片之间按码点保留重叠，并核对标题路径及原文完整性。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
class KnowledgeDocumentChunkerTest {

    private final KnowledgeDocumentChunker chunker = new KnowledgeDocumentChunker();

    @Test
    void overlapsAdjacentPlainTextParagraphs() throws IOException {
        String source = "甲乙丙丁戊己庚辛\n\n壬癸子丑寅卯辰巳\n\n午未申酉戌亥乾坤";
        int chunkSize = 13;
        int overlap = 3;

        var chunks = split(source, "TXT", chunkSize, overlap);

        assertOverlappingChunks(chunks, source, chunkSize, overlap);
    }

    @Test
    void overlapsAcrossMarkdownHeadingsAndKeepsTheNewHeadingPath() throws IOException {
        String source = "# 总览\n\n引言\n\n## 参数\n\n填写参数";
        int chunkSize = 32;
        int overlap = 16;

        var chunks = split(source, "MARKDOWN", chunkSize, overlap);

        assertOverlappingChunks(chunks, source, chunkSize, overlap);
        assertThat(chunks.getFirst().headingPath()).isEqualTo("总览");
        assertThat(chunks.getLast().headingPath()).isEqualTo("总览 > 参数");
    }

    @Test
    void preservesSupplementaryCharactersWithinAndAfterALongParagraph() throws IOException {
        String source = "甲𠮷乙😀丙𧘇丁🍀戊🚀己𠮷庚🌈辛\n\n终章结束";
        int chunkSize = 8;
        int overlap = 3;

        var chunks = split(source, "TXT", chunkSize, overlap);

        assertOverlappingChunks(chunks, source, chunkSize, overlap);
    }

    @Test
    void addsNoOverlappingTextWhenOverlapIsZero() throws IOException {
        String source = "甲乙丙丁\n\n戊己庚辛";
        int chunkSize = 4;

        var chunks = split(source, "TXT", chunkSize, 0);

        assertOverlappingChunks(chunks, source, chunkSize, 0);
    }

    @Test
    void makesProgressWhenOverlapLeavesRoomForOnlyOneNewCharacter() throws IOException {
        String source = "甲乙丙丁\n\n戊\n\n己庚\n\n辛";
        int chunkSize = 4;
        int overlap = 3;

        var chunks = split(source, "TXT", chunkSize, overlap);

        assertOverlappingChunks(chunks, source, chunkSize, overlap);
    }

    private List<TextChunk> split(String source, String format, int chunkSize, int overlap) throws IOException {
        byte[] bytes = source.getBytes(UTF_8);
        try (var input = new ByteArrayInputStream(bytes)) {
            return chunker.split(input, format, bytes.length, chunkSize, overlap, 100);
        }
    }

    private static void assertOverlappingChunks(List<TextChunk> chunks, String source, int chunkSize, int overlap) {
        assertThat(chunks).hasSizeGreaterThan(1).allSatisfy(chunk -> {
            String content = chunk.content();
            assertThat(content).isNotBlank();
            assertThat(content.codePointCount(0, content.length())).isLessThanOrEqualTo(chunkSize);
            assertThat(UTF_8.newEncoder().canEncode(content)).isTrue();
        });

        String previous = chunks.getFirst().content();
        var restored = new StringBuilder(previous);
        for (int index = 1; index < chunks.size(); index++) {
            String current = chunks.get(index).content();
            int previousLength = previous.codePointCount(0, previous.length());
            String tail = previous.substring(previous.offsetByCodePoints(0, Math.max(0, previousLength - overlap)));
            if (!tail.isEmpty()) {
                assertThat(current).as("第 %d 个切片的起始重叠", index + 1).startsWith(tail);
            }
            String newText = current.substring(tail.length());
            assertThat(newText).as("第 %d 个切片新增的正文", index + 1).isNotBlank();
            restored.append(newText);
            previous = current;
        }

        assertThat(withoutWhitespace(restored.toString())).isEqualTo(withoutWhitespace(source));
    }

    private static String withoutWhitespace(String content) {
        var result = new StringBuilder();
        content.codePoints().filter(codePoint -> !Character.isWhitespace(codePoint)).forEach(result::appendCodePoint);
        return result.toString();
    }
}
