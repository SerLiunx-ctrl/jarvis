package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.model.StyleSheet;
import org.apache.poi.hwpf.usermodel.Paragraph;
import org.apache.poi.hwpf.usermodel.Range;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRelation;
import org.apache.poi.xwpf.usermodel.XWPFSDT;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrBase;

import java.nio.file.Path;
import java.io.IOException;
import java.math.BigInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 从 Word 文档依次提取章节标题和正文块，供知识库切片器处理。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
final class KnowledgeWordDocumentReader {

    static final int MAX_HEADING_LEVEL = 9;
    private static final Pattern HEADING_STYLE = Pattern.compile("(?:heading|标题)\\s*([1-9])", Pattern.CASE_INSENSITIVE);
    private static final Pattern NON_TEXT_CONTROLS = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]");

    private KnowledgeWordDocumentReader() {
    }

    static void read(Path file, String format, Consumer<WordBlock> consumer) {
        try {
            if ("DOC".equals(format)) {
                readDoc(file, consumer);
            } else {
                KnowledgeOfficeArchive.validate(file, format);
                readDocx(file, consumer);
            }
        } catch (InvalidDocumentException exception) {
            throw exception;
        } catch (EncryptedDocumentException exception) {
            throw new InvalidDocumentException("Word 文档已加密，无法建立索引");
        } catch (IOException | InvalidFormatException | RuntimeException exception) {
            throw new InvalidDocumentException(format + " 文档损坏或格式不受支持");
        }
    }

    private static void readDoc(Path file, Consumer<WordBlock> consumer) throws IOException {
        try (var fs = new POIFSFileSystem(file.toFile(), true);
             var document = new HWPFDocument(fs)) {
            Range body = document.getRange();
            int paragraphCount = body.numParagraphs();
            for (int index = 0; index < paragraphCount; index++) {
                Paragraph paragraph = body.getParagraph(index);
                int level = paragraph.isInTable() ? 0 : docHeadingLevel(document.getStyleSheet(), paragraph);
                emit(consumer, Range.stripFields(paragraph.text()), level);
            }
        }
    }

    private static int docHeadingLevel(StyleSheet styles, Paragraph paragraph) {
        int outline = paragraph.getLvl();
        if (outline >= 0 && outline < MAX_HEADING_LEVEL) {
            return outline + 1;
        }
        int styleIndex = paragraph.getStyleIndex();
        if (styles == null || styleIndex < 0 || styleIndex >= styles.numStyles()) {
            return 0;
        }
        var style = styles.getStyleDescription(styleIndex);
        return style == null ? 0 : headingStyleLevel(style.getName());
    }

    private static void readDocx(Path file, Consumer<WordBlock> consumer) throws IOException, InvalidFormatException {
        try (var archive = OPCPackage.open(file.toFile(), PackageAccess.READ);
             var document = new XWPFDocument(archive)) {
            if (!XWPFRelation.DOCUMENT.getContentType().equals(document.getPackagePart().getContentType())) {
                throw new InvalidDocumentException("DOCX 文档损坏或格式不受支持");
            }
            XWPFStyles styles = document.getStyles();
            for (var element : document.getBodyElements()) {
                switch (element) {
                    case XWPFParagraph paragraph -> emit(consumer, paragraph.getText(),
                            docxHeadingLevel(styles, paragraph));
                    case XWPFTable table -> table.getRows().forEach(row -> emit(consumer, row.getTableCells().stream()
                            .map(XWPFTableCell::getTextRecursively).collect(Collectors.joining("\t")), 0));
                    case XWPFSDT control -> emit(consumer, control.getContent().getText(), 0);
                    default -> { }
                }
            }
        }
    }

    private static int docxHeadingLevel(XWPFStyles styles, XWPFParagraph paragraph) {
        int outline = outlineLevel(paragraph.getCTPPr());
        if (outline >= 0) {
            return outline;
        }
        String styleId = paragraph.getStyleID();
        var style = styles == null || styleId == null ? null : styles.getStyle(styleId);
        if (style != null) {
            outline = outlineLevel(style.getCTStyle().getPPr());
            if (outline >= 0) {
                return outline;
            }
            int level = headingStyleLevel(style.getName());
            if (level > 0) {
                return level;
            }
        }
        return headingStyleLevel(styleId);
    }

    private static int outlineLevel(CTPPrBase properties) {
        if (properties == null || !properties.isSetOutlineLvl() || properties.getOutlineLvl().getVal() == null) {
            return -1;
        }
        var level = properties.getOutlineLvl().getVal();
        return level.signum() >= 0 && level.compareTo(BigInteger.valueOf(MAX_HEADING_LEVEL)) < 0
                ? level.intValue() + 1 : 0;
    }

    private static int headingStyleLevel(String style) {
        if (style == null) {
            return 0;
        }
        var matcher = HEADING_STYLE.matcher(style.strip());
        return matcher.matches() ? matcher.group(1).charAt(0) - '0' : 0;
    }

    private static void emit(Consumer<WordBlock> consumer, String text, int headingLevel) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u000B', '\n')
                .replace('\u000C', '\n').replace('\u0007', '\t');
        String content = NON_TEXT_CONTROLS.matcher(normalized).replaceAll("").strip();
        if (!content.isEmpty()) {
            consumer.accept(new WordBlock(content, headingLevel));
        }
    }

    record WordBlock(String content, int headingLevel) {
    }
}
