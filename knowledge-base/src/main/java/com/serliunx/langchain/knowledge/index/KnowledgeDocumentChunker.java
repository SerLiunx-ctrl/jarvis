package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentByCharacterSplitter;
import dev.langchain4j.data.document.splitter.DocumentByRegexSplitter;
import dev.langchain4j.data.segment.TextSegment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 按文档结构切分正文，并保存 PDF 页码或 Excel 工作表及单元格范围。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Component
public class KnowledgeDocumentChunker {

    private static final Pattern ATX_HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[\\t ]+(.*)|$)");
    private static final Pattern CLOSING_HEADING_MARKERS = Pattern.compile("[\\t ]+#+[\\t ]*$");
    private static final Pattern SETEXT_MARKERS = Pattern.compile("^ {0,3}(=+|-+)[\\t ]*$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final String SENTENCE_END_MARKS = "。！？；…．.!?;";
    private static final String SENTENCE_BOUNDARY = "(?<=[" + SENTENCE_END_MARKS + "])";
    private static final int MAX_HEADING_LENGTH = 160;
    private final KnowledgeOcr ocr;
    private final ResourceUsageService usage;

    /** 创建未配置外部识别引擎的独立切片器。 */
    public KnowledgeDocumentChunker() {
        this(KnowledgeOcr.disabled());
    }

    KnowledgeDocumentChunker(KnowledgeOcr ocr) {
        this(ocr, null);
    }

    @Autowired
    KnowledgeDocumentChunker(KnowledgeOcr ocr, ResourceUsageService usage) {
        this.ocr = ocr;
        this.usage = usage;
    }

    /**
     * 读取并切分文档。Markdown 标题和 Word 标题会更新片段的标题路径，Markdown 围栏内的标记作为正文。
     * 超长正文优先在 LangChain4j 识别的句子边界切分，并从原文复制片段及重叠内容。
     *
     * @param source 由调用方负责关闭的原文件流
     * @param format 文档格式，支持文本、结构化数据、网页、演示文稿、Word、Excel、PDF 和图片
     * @param maxBytes 可以读取的最大文件字节数
     * @param chunkSize 每个片段最多包含的 Unicode 码点数
     * @param overlap 相邻片段重叠的 Unicode 码点数，前一片段较短时复制其全部内容
     * @param maxChunks 单份文档允许生成的最大片段数
     * @return 按原文顺序排列的非空片段
     * @throws IOException 无法读取文件时抛出
     * @throws InvalidDocumentException 文件过大、内容无效或片段数超过上限时抛出
     */
    public List<TextChunk> split(InputStream source, String format, int maxBytes, int chunkSize, int overlap,
                                 int maxChunks) throws IOException {
        return split(source, format, maxBytes, chunkSize, overlap, maxChunks, null);
    }

    List<TextChunk> split(InputStream source, String format, int maxBytes, int chunkSize, int overlap,
                          int maxChunks, Runnable onChunking) throws IOException {
        return split(null, source, format, maxBytes, chunkSize, overlap, maxChunks, onChunking);
    }

    /** 对切分、预览和重建统一按原件账号实际调用的 OCR 页数计费，纯文本页不扣额度。 */
    public List<TextChunk> split(UUID owner, InputStream source, String format, int maxBytes, int chunkSize, int overlap,
                                 int maxChunks, Runnable onChunking) throws IOException {
        return split(owner, source, format, maxBytes, chunkSize, overlap, maxChunks, onChunking, null);
    }

    List<TextChunk> split(UUID owner, InputStream source, String format, int maxBytes, int chunkSize, int overlap,
                          int maxChunks, Runnable onChunking, ImageInsight image) throws IOException {
        return split(owner,source,format,maxBytes,chunkSize,overlap,maxChunks,onChunking,image,
                new ProcessingSession(com.serliunx.langchain.knowledge.dto.Processing.Rules.defaults(chunkSize,overlap),false));
    }

    List<TextChunk> split(UUID owner, InputStream source, String format, int maxBytes, int chunkSize, int overlap,
                          int maxChunks, Runnable onChunking, ImageInsight image, ProcessingSession session) throws IOException {
        Runnable beforeOcr = () -> {
            if (usage != null) usage.ocrPage(Objects.requireNonNull(owner, "缺少 OCR 所属账号"));
        };
        if (maxBytes < 0 || maxBytes == Integer.MAX_VALUE || chunkSize < 1 || overlap < 0
                || overlap >= chunkSize || maxChunks < 1) {
            throw new IllegalArgumentException("文档切分参数无效");
        }

        var collector = new ChunkCollector(chunkSize, overlap, maxChunks, onChunking,session);
        if ("TXT".equals(format) || "MARKDOWN".equals(format)) {
            try (var reader = KnowledgeDocumentInput.text(source, maxBytes)) {
                if ("MARKDOWN".equals(format)) splitMarkdown(reader, collector);
                else splitPlainText(reader, collector);
                return collector.result();
            } catch (CharacterCodingException exception) {
                throw new InvalidDocumentException("文档不是有效的 UTF-8 文本");
            }
        }
        if ("PNG".equals(format) || "JPEG".equals(format)) {
            String text = KnowledgeDocumentInput.withFile(source, maxBytes, file -> image == null ? ocr.image(file, beforeOcr) : image.image(file));
            try (var reader = new BufferedReader(new StringReader(text))) {
                splitPlainText(reader, collector);
                return collector.result();
            }
        }
        return KnowledgeDocumentInput.withFile(source, maxBytes,
                file -> splitBinary(file, format, collector, onChunking, beforeOcr, image));
    }

    private List<TextChunk> splitBinary(Path file, String format, ChunkCollector collector,
                                        Runnable onChunking, Runnable beforeOcr, ImageInsight image) {
        var rules=collector.session.rules;
        switch (format) {
            case "PPT","PPTX","HTML","XML","JSON","CSV" -> AdditionalDocumentReader.read(file,format,rules,block -> {
                if (block.page()!=null) collector.beginSource(block.heading(),block.page(),null,null);
                else if (block.heading()!=null && !Objects.equals(block.heading(),collector.headingPath)) collector.beginSection(block.heading());
                collector.appendBlock(block.value());
            });
            case "DOC", "DOCX" -> splitWord(file, format, collector);
            case "XLS", "XLSX" -> KnowledgeSpreadsheetReader.read(file, format, collector.chunkSize, rules.headerRows(),rules.joinColumn(),table -> {
                collector.beginSource(table.sheetName(), null, table.sheetName(), table.cellRange());
                collector.appendBlock(table.content());
            });
            case "PDF" -> KnowledgePdfReader.read(file, ocr, onChunking, beforeOcr, image,rules.removeMargins(),rules.pdfColumns(), page -> {
                collector.beginSource(null, page.number(), null, null);
                for (String paragraph : page.content().split("\\n[ \\t]*\\n+")) {
                    collector.appendBlock(paragraph.strip());
                }
            });
            case null, default -> throw new InvalidDocumentException("文档格式不支持建立索引");
        }
        if (image != null) {
            int[] count = {0};
            image.office(file, format, value -> {
                collector.beginSource("内嵌图片 " + (++count[0]), null, null, null);
                collector.appendBlock(value);
            });
        }
        return collector.result();
    }

    private static void splitWord(Path file, String format, ChunkCollector collector) {
        var headings = new String[KnowledgeWordDocumentReader.MAX_HEADING_LEVEL];
        KnowledgeWordDocumentReader.read(file, format, block -> {
            if (block.headingLevel() > 0 && !isBlank(block.content())) {
                beginSection(collector, headings, block.headingLevel(), block.content().replace('\n', ' ').strip());
            }
            collector.appendBlock(block.content());
        });
    }

    private static void splitPlainText(BufferedReader reader, ChunkCollector collector) throws IOException {
        var paragraph = new StringBuilder();
        for (String line; (line = reader.readLine()) != null; ) {
            if (paragraph.length() >= 1024 * 1024) flushBlock(paragraph, collector);
            if (isBlank(line)) {
                flushBlock(paragraph, collector);
            } else {
                appendLine(paragraph, line);
            }
        }
        flushBlock(paragraph, collector);
    }

    private static void splitMarkdown(BufferedReader reader, ChunkCollector collector) throws IOException {
        var paragraph = new StringBuilder();
        var headings = new String[6];
        Fence openFence = null;
        for (String line; (line = reader.readLine()) != null; ) {
            if (paragraph.length() >= 1024 * 1024) flushBlock(paragraph, collector);
            if (openFence != null) {
                appendLine(paragraph, line);
                if (openFence.closesWith(line)) {
                    flushBlock(paragraph, collector);
                    openFence = null;
                }
                continue;
            }

            Fence fence = Fence.opening(line);
            if (fence != null) {
                flushBlock(paragraph, collector);
                appendLine(paragraph, line);
                openFence = fence;
                continue;
            }

            var heading = ATX_HEADING.matcher(line);
            var underline = SETEXT_MARKERS.matcher(line);
            if (heading.matches()) {
                flushBlock(paragraph, collector);
                String title = heading.group(2) == null ? "" : heading.group(2);
                title = CLOSING_HEADING_MARKERS.matcher(" " + title).replaceFirst("").strip();
                beginSection(collector, headings, heading.group(1).length(), title);
                collector.appendBlock(line);
            } else if (!paragraph.isEmpty() && underline.matches()) {
                int level = underline.group(1).charAt(0) == '=' ? 1 : 2;
                beginSection(collector, headings, level, paragraph.toString().replace('\n', ' ').strip());
                appendLine(paragraph, line);
                flushBlock(paragraph, collector);
            } else if (isBlank(line)) {
                flushBlock(paragraph, collector);
            } else {
                appendLine(paragraph, line);
            }
        }
        flushBlock(paragraph, collector);
    }

    private static void beginSection(ChunkCollector collector, String[] headings, int level, String title) {
        Arrays.fill(headings, level - 1, headings.length, null);
        if (!isBlank(title)) {
            headings[level - 1] = title.substring(0, title.offsetByCodePoints(0,
                    Math.min(title.codePointCount(0, title.length()), MAX_HEADING_LENGTH)));
        }
        String path = Arrays.stream(headings).filter(Objects::nonNull).collect(Collectors.joining(" > "));
        collector.beginSection(path.isEmpty() ? null : path);
    }

    private static void appendLine(StringBuilder paragraph, String line) {
        if (!paragraph.isEmpty()) {
            paragraph.append('\n');
        }
        paragraph.append(line);
    }

    private static void flushBlock(StringBuilder paragraph, ChunkCollector collector) {
        if (!paragraph.isEmpty()) {
            collector.appendBlock(paragraph.toString());
            paragraph.setLength(0);
        }
    }

    private static boolean isBlank(String text) {
        return text.codePoints().allMatch(KnowledgeDocumentChunker::isWhitespace);
    }

    private static boolean isWhitespace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    /**
     * 保存片段正文与所在章节的标题路径。
     *
     * @param content 片段正文
     * @param headingPath Markdown 或 Word 标题路径，Excel 切片取工作表名称
     * @param pageNumber PDF 原文页码，从 1 开始
     * @param sheetName Excel 工作表名称
     * @param cellRange Excel 原文单元格范围
     */
    public record TextChunk(String content, String headingPath, Integer pageNumber, String sheetName, String cellRange) {
    }

    /** 表示原文件无法切分为可用于索引的文本片段。 */
    public static final class InvalidDocumentException extends IllegalArgumentException {

        InvalidDocumentException(String message) {
            super(message);
        }
    }

    private record Fence(char marker, int length) {

        private static Fence opening(String line) {
            var match = FENCE.matcher(line);
            if (!match.matches()) {
                return null;
            }
            String markers = match.group(1);
            char marker = markers.charAt(0);
            if (marker == '`' && match.group(2).indexOf('`') >= 0) {
                return null;
            }
            return new Fence(marker, markers.length());
        }

        private boolean closesWith(String line) {
            var match = FENCE.matcher(line);
            if (!match.matches()) {
                return false;
            }
            String markers = match.group(1);
            return markers.charAt(0) == marker && markers.length() >= length && isBlank(match.group(2));
        }
    }

    private static final class ChunkCollector {

        // 单份结果包括切片重叠部分。限制累计字符，避免极大切片或高重叠参数放大内存。
        private static final int MAX_RESULT_CHARS = 32 * 1024 * 1024;
        private final int chunkSize;
        private final int overlap;
        private final int maxChunks;
        private final List<TextChunk> chunks = new ArrayList<>();
        private final StringBuilder pending = new StringBuilder();
        private int pendingSize;
        private int collectedCharacters;
        private int previousChunkSize;
        private String headingPath;
        private Integer pageNumber;
        private String sheetName;
        private String cellRange;
        private Runnable onChunking;
        private final ProcessingSession session;

        private ChunkCollector(int chunkSize, int overlap, int maxChunks, Runnable onChunking,ProcessingSession session) {
            this.session=session;
            this.chunkSize = chunkSize;
            this.overlap = overlap;
            this.maxChunks = maxChunks;
            this.onChunking = onChunking;
        }

        private void beginSection(String path) {
            flush();
            headingPath = session.field(path);
            if (headingPath!=null && headingPath.codePointCount(0,headingPath.length())>1024) {
                headingPath=headingPath.substring(0,headingPath.offsetByCodePoints(0,1024));
            }
        }

        private void beginSource(String heading, Integer page, String sheet, String range) {
            beginSection(heading);
            // 页和单元格范围必须准确覆盖片段正文，重叠只在同一来源范围内保留。
            previousChunkSize = 0;
            pageNumber = page;
            sheetName = session.field(sheet);
            cellRange = range;
        }

        private void appendBlock(String content) {
            content=session.text(content);
            if (isBlank(content)) {
                return;
            }
            if (onChunking != null) {
                onChunking.run();
                onChunking = null;
            }
            int size = content.codePointCount(0, content.length());
            if (pendingSize > 0 && size <= chunkSize - pendingSize - 2) {
                checkBudget(content.length() + 2);
                pending.append("\n\n").append(content);
                pendingSize += 2 + size;
                return;
            }
            flush();
            appendFreshBlock(content, size);
        }

        private void appendFreshBlock(String content, int remaining) {
            int start = 0;
            boolean firstPart = true;
            while (remaining > 0) {
                int firstText = nextNonWhitespace(content, start);
                if (firstText == content.length()) {
                    return;
                }

                int prefixSize = Math.min(overlap, previousChunkSize);
                int available = chunkSize - prefixSize;
                int leadingWhitespace = content.codePointCount(start, firstText);
                if (leadingWhitespace >= available) {
                    // 即使重叠占满大部分容量，也要为新正文保留一个码点。
                    int skip = leadingWhitespace - available + 1;
                    start = content.offsetByCodePoints(start, skip);
                    remaining -= skip;
                    leadingWhitespace -= skip;
                }
                int separator = firstPart && prefixSize > 0
                        ? separatorSize(available, remaining, leadingWhitespace) : 0;
                int capacity = available - separator;
                int end = remaining <= capacity ? content.length()
                        : splitEnd(content, start, capacity, leadingWhitespace + 1);
                int consumed = content.codePointCount(start, end);

                checkBudget(end - start + separator);
                if (prefixSize > 0) {
                    String previous = chunks.getLast().content();
                    int from = previous.offsetByCodePoints(previous.length(), -prefixSize);
                    checkBudget(previous.length() - from + end - start + separator);
                    pending.append(previous, from, previous.length());
                }
                pending.append("\n".repeat(separator)).append(content, start, end);
                pendingSize = prefixSize + separator + consumed;
                remaining -= consumed;
                if (remaining > 0 || !firstPart) {
                    flush();
                }
                start = end;
                firstPart = false;
            }
        }

        private static int nextNonWhitespace(String content, int start) {
            while (start < content.length()) {
                int codePoint = content.codePointAt(start);
                if (!isWhitespace(codePoint)) {
                    break;
                }
                start += Character.charCount(codePoint);
            }
            return start;
        }

        private static int separatorSize(int available, int remaining, int leadingWhitespace) {
            int needed = remaining <= available ? remaining : leadingWhitespace + 1;
            return Math.min(2, available - needed);
        }

        private static int splitEnd(String content, int start, int capacity, int minimum) {
            int end = content.offsetByCodePoints(start, capacity);
            int earliest = content.offsetByCodePoints(start, Math.max(capacity - capacity / 4, minimum));
            if (earliest == end) {
                return end;
            }
            int sentenceEnd = findSentenceEnd(content, start, end);
            if (sentenceEnd >= earliest) {
                return sentenceEnd;
            }
            for (int candidate = end; candidate >= earliest; ) {
                int previous = content.codePointBefore(candidate);
                if (isWhitespace(previous) || "。！？；，、：.!?;,:".indexOf(previous) >= 0) {
                    return candidate;
                }
                candidate -= Character.charCount(previous);
            }
            return end;
        }

        private static int findSentenceEnd(String content, int start, int limit) {
            int probeEnd = content.offsetByCodePoints(limit, 1);
            String probe = content.substring(start, probeEnd).trim();
            int probeStart = start;
            while (probeStart < limit && content.charAt(probeStart) <= ' ') {
                probeStart++;
            }
            int charLimit = limit - probeStart;
            if (charLimit <= 0 || probe.length() <= charLimit) {
                return -1;
            }

            DocumentSplitter splitter = new DocumentByRegexSplitter(SENTENCE_BOUNDARY, "", charLimit, 0,
                    new DocumentByCharacterSplitter(charLimit, 0));
            List<TextSegment> segments = splitter.split(Document.from(probe));
            if (segments.size() < 2) {
                return -1;
            }

            // 切分器会裁剪片段首尾的空白，只有能定位回原文的完整句尾才可用作切点。
            String first = segments.getFirst().text();
            int candidate = probeStart + first.length();
            if (candidate <= limit && SENTENCE_END_MARKS.indexOf(first.codePointBefore(first.length())) >= 0
                    && content.startsWith(first, probeStart)) {
                return candidate;
            }
            return -1;
        }

        private void checkBudget(int additional) {
            if (additional > MAX_RESULT_CHARS - collectedCharacters - pending.length()) {
                throw new InvalidDocumentException("切片正文总量过大，请分卷上传或降低重叠长度");
            }
        }

        private void flush() {
            if (pendingSize == 0) {
                return;
            }
            if (chunks.size() >= maxChunks) {
                throw new InvalidDocumentException("文档生成的片段过多，无法建立索引");
            }
            chunks.add(new TextChunk(pending.toString(), headingPath, pageNumber, sheetName, cellRange));
            collectedCharacters += pending.length();
            previousChunkSize = pendingSize;
            pending.setLength(0);
            pendingSize = 0;
        }

        private List<TextChunk> result() {
            flush();
            if (chunks.isEmpty()) {
                throw new InvalidDocumentException("文档没有可索引的文本");
            }
            return List.copyOf(chunks);
        }
    }
}
