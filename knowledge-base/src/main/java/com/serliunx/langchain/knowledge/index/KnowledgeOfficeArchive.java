package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipInputStream;

/**
 * 在解析 OOXML 文件之前校验压缩包的条目数量和累计展开大小。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
final class KnowledgeOfficeArchive {

    private static final int MAX_ENTRIES = 1_000;
    private static final long MAX_EXPANDED_BYTES = 64L * 1024 * 1024;

    private KnowledgeOfficeArchive() {
    }

    static void validate(Path file, String format) throws IOException {
        int entries = 0;
        long expandedBytes = 0;
        var buffer = new byte[8192];
        try (var zip = new ZipInputStream(Files.newInputStream(file))) {
            while (zip.getNextEntry() != null) {
                if (++entries > MAX_ENTRIES) {
                    throw new InvalidDocumentException(format + " 文档包含过多文件条目，无法建立索引");
                }
                for (int count; (count = zip.read(buffer)) != -1; ) {
                    expandedBytes += count;
                    if (expandedBytes > MAX_EXPANDED_BYTES) {
                        throw new InvalidDocumentException(format + " 文档解压后超过大小上限，无法建立索引");
                    }
                }
            }
        }
    }
}
