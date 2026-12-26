package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 通过受限的本地 Tesseract 子进程识别图片和缺少文本层的 PDF 页面。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
final class KnowledgeOcr {

    private static final long MAX_PIXELS = 16_000_000;
    private static final int MAX_OUTPUT = 1024 * 1024;
    private final boolean enabled;
    private final int maxPages;
    private final int timeout;
    private final List<String> command;

    KnowledgeOcr(@Value("${jarvis.knowledge.ocr.enabled:false}") boolean enabled,
                 @Value("${jarvis.knowledge.ocr.executable:tesseract}") String executable,
                 @Value("${jarvis.knowledge.ocr.docker-image:}") String image,
                 @Value("${jarvis.knowledge.ocr.languages:chi_sim+eng}") String languages,
                 @Value("${jarvis.knowledge.ocr.max-pages:50}") int maxPages,
                 @Value("${jarvis.knowledge.ocr.timeout-seconds:30}") int timeout) {
        Assert.isTrue(maxPages > 0 && timeout >= 1 && timeout <= 60, "OCR 页数和超时设置无效");
        Assert.isTrue(languages.matches("[\\w]+(\\+[\\w]+)*"), "OCR 识别语言无效");
        this.enabled = enabled;
        this.maxPages = maxPages;
        this.timeout = timeout;
        var args = new ArrayList<String>();
        if (image.isBlank()) {
            args.add(executable);
        } else {
            Assert.isTrue(image.matches("[\\w][\\w./:@-]*"), "OCR 镜像名称无效");
            args.addAll(List.of("docker", "run", "--pull=never", "--rm", "--network=none", "--read-only",
                    "--cap-drop=ALL", "--security-opt=no-new-privileges", "--memory=512m", "--pids-limit=64",
                    "-i", image));
        }
        args.addAll(List.of("stdin", "stdout", "-l", languages));
        this.command = List.copyOf(args);
    }

    static KnowledgeOcr disabled() {
        return new KnowledgeOcr(false, "tesseract", "", "chi_sim+eng", 50, 30);
    }

    boolean enabled() {
        return enabled;
    }

    String image(byte[] bytes) {
        return KnowledgeDocumentInput.withBytes(bytes, file -> image(file, () -> {}));
    }

    String image(Path file, Runnable beforeOcr) {
        if (!enabled) {
            throw new InvalidDocumentException("识别图片需要在服务端启用 OCR");
        }
        try (var input = new FileImageInputStream(file.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new InvalidDocumentException("图片文件损坏，无法读取");
            }
            var reader = readers.next();
            try {
                reader.setInput(input);
                checkSize(reader.getWidth(0), reader.getHeight(0));
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            throw new InvalidDocumentException("图片文件损坏，无法读取");
        }
        String result;
        try (var input = Files.newInputStream(file)) {
            beforeOcr.run();
            result = recognize(input);
        } catch (IOException failure) {
            throw new InvalidDocumentException("无法读取待识别图片");
        }
        if (result.isBlank()) {
            throw new InvalidDocumentException("OCR 未能识别出图片中的文字，请检查清晰度和识别语言");
        }
        return result;
    }

    String page(PDFRenderer renderer, PDPage page, int pageNumber, int scanned, Runnable beforeOcr) throws IOException {
        if (scanned > maxPages) {
            throw new InvalidDocumentException("PDF 中需要 OCR 的页数超过上限，请分卷上传");
        }
        var box = page.getCropBox();
        float scale = 200f / 72;
        checkSize(box.getWidth() * scale, box.getHeight() * scale);
        beforeOcr.run();
        renderer.setSubsamplingAllowed(true);
        var image = renderer.renderImage(pageNumber - 1, scale, ImageType.GRAY);
        try (var buffer = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", buffer);
            return recognize(new ByteArrayInputStream(buffer.toByteArray()));
        } finally {
            image.flush();
        }
    }

    private static void checkSize(double width, double height) {
        if (!(width >= 1 && height >= 1 && width <= 20000 && height <= 20000 && width * height <= MAX_PIXELS)) {
            throw new InvalidDocumentException("OCR 图片尺寸超过限制，请缩小图片或页面");
        }
    }

    private String recognize(InputStream content) {
        try {
            var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("OMP_THREAD_LIMIT", "1");
            Process process = builder.start();
            try {
                // 同时读写有界管道，进程启动后的读写和退出等待均计入超时。
                var input = new FutureTask<Void>(() -> {
                    try (var stdin = process.getOutputStream()) {
                        content.transferTo(stdin);
                    }
                    return null;
                });
                var output = new FutureTask<byte[]>(() -> {
                    try (var stdout = process.getInputStream()) {
                        return stdout.readNBytes(MAX_OUTPUT + 1);
                    }
                });
                Thread.startVirtualThread(input);
                Thread.startVirtualThread(output);
                if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                    throw new TimeoutException();
                }
                input.get(1, TimeUnit.SECONDS);
                byte[] text = output.get(1, TimeUnit.SECONDS);
                if (text.length > MAX_OUTPUT) {
                    throw new InvalidDocumentException("OCR 单页识别文字量超过限制");
                }
                if (process.exitValue() != 0) {
                    throw new InvalidDocumentException("OCR 识别失败，请检查图片、识别引擎和语言包");
                }
                return new String(text, UTF_8).replace("\0", "").strip();
            } finally {
                process.destroyForcibly();
            }
        } catch (TimeoutException exception) {
            throw new InvalidDocumentException("OCR 识别超时，请降低图片分辨率后重试");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new InvalidDocumentException("OCR 识别已中断");
        } catch (ExecutionException | IOException exception) {
            throw new InvalidDocumentException("OCR 服务不可用，请检查识别引擎和语言包");
        }
    }
}
