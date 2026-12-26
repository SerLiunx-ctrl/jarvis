package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.springframework.util.unit.DataSize;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 对索引、切分预览和 Office 预览统一限制输入大小。文本流式读取，需随机访问的二进制文件落临时盘。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class KnowledgeDocumentInput {

    private KnowledgeDocumentInput() {
    }

    /** 将部署上传上限转换为安全的单文件读取限制，禁用容器限制时仍保留默认的 200 MiB 边界。 */
    public static int limit(DataSize configured) {
        return configured.toBytes() < 0 ? 200 * 1024 * 1024
                : (int) Math.min(configured.toBytes(), Integer.MAX_VALUE - 1L);
    }

    /** 以固定缓冲区暂存原件并在解析完成或失败后释放文件，调用方仍负责关闭原始流。 */
    public static <T> T withFile(InputStream source, int limit, Function<Path, T> parser) throws IOException {
        Path path = Files.createTempFile("jarvis-document-", ".tmp");
        try {
            Files.copy(new LimitedStream(source, limit), path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return parser.apply(path);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    static <T> T withBytes(byte[] content, Function<Path, T> parser) {
        try {
            return withFile(new ByteArrayInputStream(content), content.length, parser);
        } catch (IOException failure) {
            throw new InvalidDocumentException("无法准备文档解析临时文件");
        }
    }

    static BufferedReader text(InputStream source, int limit) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(new LimitedStream(source, limit), UTF_8.newDecoder()) {
            private int lineLength;

            /** 在 BufferedReader 拼接整行之前拦截异常长行、空字符，防止单行占满堆。 */
            @Override
            public int read(char[] buffer, int offset, int length) throws IOException {
                int count = super.read(buffer, offset, length);
                for (int i = offset; i < offset + count; i++) {
                    char current = buffer[i];
                    if (current == 0) throw new InvalidDocumentException("文档包含无效的空字符");
                    if (current == '\n' || current == '\r') {
                        lineLength = 0;
                    } else if (++lineLength > 8 * 1024 * 1024) {
                        throw new InvalidDocumentException("文本单行超过 8388608 个字符，请先换行分段");
                    }
                }
                return count;
            }
        });
        reader.mark(1);
        if (reader.read() != '\uFEFF') reader.reset();
        return reader;
    }

    private static final class LimitedStream extends FilterInputStream {
        private int remaining;

        private LimitedStream(InputStream source, int limit) {
            super(source);
            remaining = limit;
        }

        /** 读取一个字节，超出声明上限时中止。 */
        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value >= 0) consume(1);
            return value;
        }

        /** 每次最多多读取一个字节以区分恰好达到上限和超限。 */
        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = in.read(buffer, offset, Math.min(remaining + 1, length));
            if (count > 0) consume(count);
            return count;
        }

        private void consume(int size) {
            remaining -= size;
            if (remaining < 0) throw new InvalidDocumentException("文档大小超过上传限制，无法建立索引");
        }

        /** 原件流由上层存储组件关闭。 */
        @Override
        public void close() {
        }
    }
}
