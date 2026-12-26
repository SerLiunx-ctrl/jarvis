package com.serliunx.langchain.knowledge.index;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证图片 OCR 关闭时的兼容提示、资源限制以及真实识别引擎的混合文档结果。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class KnowledgeOcrTest {

    @Test
    void disabledAndInvalidImagesFailBeforeLaunchingProcesses() {
        assertThatThrownBy(() -> KnowledgeOcr.disabled().image(new byte[0]))
                .isInstanceOf(KnowledgeDocumentChunker.InvalidDocumentException.class).hasMessageContaining("启用 OCR");
        var ocr = new KnowledgeOcr(true, "absent", "", "eng", 2, 10);
        assertThatThrownBy(() -> ocr.image(new byte[0])).hasMessageContaining("图片文件损坏");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "JARVIS_TEST_OCR_IMAGE", matches = ".+")
    void recognizesEnglishAndChineseInImagesAndOnlyScannedPdfPages() throws IOException {
        var engine = new KnowledgeOcr(true, "", System.getenv("JARVIS_TEST_OCR_IMAGE"), "chi_sim+eng", 1, 30);
        var chunker = new KnowledgeDocumentChunker(engine);
        var image = new BufferedImage(1500, 360, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, 1500, 360);
        graphics.setColor(Color.BLACK);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 96));
        graphics.drawString("JARVIS REPORT 2026", 80, 130);
        graphics.drawString("知识库测试", 80, 270);
        graphics.dispose();
        for (String format : new String[]{"PNG", "JPEG"}) {
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(image, format, bytes);
            var chunks = chunker.split(new ByteArrayInputStream(bytes.toByteArray()), format, bytes.size(), 1000, 0, 5);
            assertThat(chunks.getFirst().content().replace(" ", "")).contains("REPORT2026", "知识库");
        }
        try (var document = new PDDocument()) {
            var first = new PDPage();
            var second = new PDPage();
            document.addPage(first);
            document.addPage(second);
            try (var text = new PDPageContentStream(document, first)) {
                text.beginText();
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                text.newLineAtOffset(50, 500);
                text.showText("Text layer");
                text.endText();
            }
            try (var scan = new PDPageContentStream(document, second)) {
                scan.drawImage(LosslessFactory.createFromImage(document, image), 20, 500, 550, 132);
            }
            var bytes = new ByteArrayOutputStream();
            document.save(bytes);
            var chunks = chunker.split(new ByteArrayInputStream(bytes.toByteArray()), "PDF", bytes.size(), 1000, 0, 5);
            assertThat(chunks).extracting(KnowledgeDocumentChunker.TextChunk::pageNumber).containsExactly(1, 2);
            assertThat(chunks.getFirst().content()).isEqualTo("Text layer");
            assertThat(chunks.getLast().content().replace(" ", "")).contains("REPORT2026", "知识库");
        }
    }
}
