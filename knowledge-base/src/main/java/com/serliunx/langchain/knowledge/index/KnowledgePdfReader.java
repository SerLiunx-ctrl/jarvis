package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.StringWriter;
import java.util.function.Consumer;

/**
 * 按页提取 PDF 文本层，保留页面的物理顺序和页码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
final class KnowledgePdfReader {

    private static final int MAX_PAGES = 1_000;
    private static final long MAX_TEXT_LENGTH = 8L * 1024 * 1024;

    private KnowledgePdfReader() {
    }

    static void read(byte[] bytes, Consumer<PageText> consumer) {
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new InvalidDocumentException("PDF 文档已加密，无法建立索引");
            }
            if (document.getNumberOfPages() > MAX_PAGES) {
                throw new InvalidDocumentException("PDF 文档页数超过索引上限");
            }
            var text = new StringWriter();
            var stripper = new PageStripper(text, consumer);
            stripper.writeText(document, text);
            if (!stripper.hasText) {
                throw new InvalidDocumentException("PDF 没有可索引的文本层，扫描件需先进行 OCR");
            }
        } catch (InvalidPasswordException exception) {
            throw new InvalidDocumentException("PDF 文档已加密，无法建立索引");
        } catch (InvalidDocumentException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new InvalidDocumentException("PDF 文档损坏或无法提取文本");
        }
    }

    record PageText(int number, String content) {
    }

    private static final class PageStripper extends PDFTextStripper {
        private final StringWriter pageText;
        private final Consumer<PageText> consumer;
        private long extractedLength;
        private boolean hasText;

        private PageStripper(StringWriter pageText, Consumer<PageText> consumer) throws IOException {
            this.pageText = pageText;
            this.consumer = consumer;
            setSortByPosition(true);
            setLineSeparator("\n");
            setParagraphEnd("\n\n");
        }

        @Override
        protected void endPage(PDPage page) {
            extractedLength += pageText.getBuffer().length();
            if (extractedLength > MAX_TEXT_LENGTH) {
                throw new InvalidDocumentException("PDF 文本量超过索引上限");
            }
            String content = pageText.toString().replace("\0", "").strip();
            pageText.getBuffer().setLength(0);
            if (!content.isBlank()) {
                hasText = true;
                consumer.accept(new PageText(getCurrentPageNo(), content));
            }
        }
    }
}
