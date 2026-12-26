package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Path;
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

    static void read(Path file, KnowledgeOcr ocr, Runnable heartbeat, Runnable beforeOcr, Consumer<PageText> consumer) {
        read(file, ocr, heartbeat, beforeOcr, null, consumer);
    }

    static void read(Path file, KnowledgeOcr ocr, Runnable heartbeat, Runnable beforeOcr,
                     ImageInsight image, Consumer<PageText> consumer) {
        read(file,ocr,heartbeat,beforeOcr,image,false,"NORMAL",consumer);
    }

    static void read(Path file, KnowledgeOcr ocr, Runnable heartbeat, Runnable beforeOcr,
                     ImageInsight image, boolean margins, String columns, Consumer<PageText> consumer) {
        try (var document = Loader.loadPDF(file.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (document.isEncrypted()) {
                throw new InvalidDocumentException("PDF 文档已加密，无法建立索引");
            }
            if (document.getNumberOfPages() > MAX_PAGES) {
                throw new InvalidDocumentException("PDF 文档页数超过索引上限");
            }
            var text = new StringWriter();
            var pages = new java.util.ArrayList<PageText>();
            var stripper = new PageStripper(text, pages::add, ocr, new PDFRenderer(document), heartbeat, beforeOcr, image, columns);
            stripper.writeText(document, text);
            PdfLayout.publish(pages,margins,consumer);
            if (!stripper.hasText) {
                if (image != null || ocr.enabled()) {
                    throw new InvalidDocumentException("OCR 未能从 PDF 识别出文字，请检查扫描件清晰度和识别语言");
                }
                throw new InvalidDocumentException("PDF 没有可索引的文本层，扫描件需先进行 OCR");
            }
        } catch (InvalidPasswordException exception) {
            throw new InvalidDocumentException("PDF 文档已加密，无法建立索引");
        } catch (InvalidDocumentException | ApiException exception) {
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
        private final KnowledgeOcr ocr;
        private final PDFRenderer renderer;
        private final Runnable heartbeat;
        private final Runnable beforeOcr;
        private final ImageInsight image;
        private final PdfLayout layout;
        private int scanned;
        private long extractedLength;
        private boolean hasText;

        private PageStripper(StringWriter pageText, Consumer<PageText> consumer, KnowledgeOcr ocr,
                             PDFRenderer renderer, Runnable heartbeat, Runnable beforeOcr, ImageInsight image, String columns) throws IOException {
            this.layout = new PdfLayout(columns);
            this.image = image;
            this.ocr = ocr;
            this.renderer = renderer;
            this.heartbeat = heartbeat;
            this.beforeOcr = beforeOcr;
            this.pageText = pageText;
            this.consumer = consumer;
            setSortByPosition(true);
            setLineSeparator("\n");
            setParagraphEnd("\n\n");
        }

        @Override
        protected void writeString(String text, java.util.List<org.apache.pdfbox.text.TextPosition> positions) throws IOException {
            layout.add(positions);
            super.writeString(text,positions);
        }

        @Override
        protected void endPage(PDPage page) throws IOException {
            String content = pageText.toString().replace("\0", "").strip();
            content = layout.finish(content, page.getCropBox().getWidth());
            pageText.getBuffer().setLength(0);
            if (image != null && page.hasContents()) {
                if (heartbeat != null) heartbeat.run();
                String description = image.page(renderer, page, getCurrentPageNo(), content.isBlank());
                if (!description.isBlank()) content = (content + "\n\n" + description).strip();
            } else if (ocr.enabled() && content.isBlank() && page.hasContents()) {
                // 多页 OCR 可能长于一次索引租约，逐页沿用任务自身的领取凭据续期。
                if (scanned > 0 && heartbeat != null) {
                    heartbeat.run();
                }
                content = ocr.page(renderer, page, getCurrentPageNo(), ++scanned, beforeOcr);
            }
            extractedLength += content.length();
            if (extractedLength > MAX_TEXT_LENGTH) {
                throw new InvalidDocumentException("PDF 文本量超过索引上限");
            }
            if (!content.isBlank()) {
                hasText = true;
                consumer.accept(new PageText(getCurrentPageNo(), content));
            }
        }
    }
}
