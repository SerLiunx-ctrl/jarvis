package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.ModelDirectory.Intelligence;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.service.KnowledgeModelService;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/**
 * 对原始图片、包含图像的 PDF 页面以及 Office 嵌图执行有界的视觉理解和文字识别。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class ImageInsight {
    private static final int MAX_PICTURES=50;
    private static final int MAX_BYTES=12*1024*1024;
    private final Intelligence settings;
    private final KnowledgeModelService models;
    private final Runnable before;
    private int calls;

    ImageInsight(Intelligence settings,KnowledgeModelService models,Runnable before) {
        this.settings=settings;
        this.models=models;
        this.before=before;
    }

    String image(Path file) {
        try (var stream=Files.newInputStream(file)) {
            return read(stream);
        } catch (IOException invalid) {
            throw new InvalidDocumentException("无法读取待识别图片");
        }
    }

    String page(PDFRenderer renderer, PDPage page,int number,boolean blank) throws IOException {
        if (!blank && (settings.visionModelId()==null || !hasGraphic(page))) return "";
        var box=page.getCropBox();
        float w=box.getWidth(), h=box.getHeight();
        if (!(w>0 && h>0 && w<=20_000 && h<=20_000)) throw new InvalidDocumentException("PDF 图像页面尺寸无效");
        float scale=Math.min(2.0f,1600f/Math.max(w,h));
        renderer.setSubsamplingAllowed(true);
        var image=renderer.renderImage(number-1,scale,ImageType.RGB);
        try {
            return interpret(image,blank);
        } finally {
            image.flush();
        }
    }

    private boolean hasGraphic(PDPage page) {
        var resources=page.getResources();
        return resources!=null && resources.getXObjectNames().iterator().hasNext();
    }

    void office(Path file,String format,Consumer<String> emit) {
        try {
            switch (format) {
                case "DOCX","XLSX","PPTX" -> {
                    // 正文解析已先通过压缩包预算校验，仅允许归档内实际存在的图片，不跟随外部资源。
                    String prefix="DOCX".equals(format)?"word/media/":"PPTX".equals(format)?"ppt/media/":"xl/media/";
                    try (var archive=new ZipFile(file.toFile())) {
                        var entries=archive.entries();
                        while (entries.hasMoreElements()) {
                            var entry=entries.nextElement();
                            var name=entry.getName().toLowerCase(Locale.ROOT);
                            if (!name.startsWith(prefix) || !name.matches(".*\\.(png|jpg|jpeg|gif|bmp)")) continue;
                            try (var source=archive.getInputStream(entry)) {
                                emit.accept(read(source));
                            }
                        }
                    }
                }
                case "DOC" -> {
                    try (var fs=new POIFSFileSystem(file.toFile(),true);var doc=new HWPFDocument(fs)) {
                        for (var picture:doc.getPicturesTable().getAllPictures()) {
                            if (supported(picture.getMimeType())) emit.accept(read(new ByteArrayInputStream(picture.getContent())));
                        }
                    }
                }
                case "XLS" -> {
                    try (var fs=new POIFSFileSystem(file.toFile(),true);var book=new HSSFWorkbook(fs)) {
                        for (var picture:book.getAllPictures()) {
                            if (supported(picture.getMimeType())) emit.accept(read(new ByteArrayInputStream(picture.getData())));
                        }
                    }
                }
                default -> { }
            }
        } catch (ApiException | InvalidDocumentException error) {
            throw error;
        } catch (IOException | RuntimeException invalid) {
            throw new InvalidDocumentException("无法解析 Office 嵌入图片，请检查原件或关闭视觉模型");
        }
    }

    private boolean supported(String type) {
        return "image/jpeg".equals(type) || "image/png".equals(type) || "image/bmp".equals(type) || "image/gif".equals(type);
    }

    private String read(InputStream source) throws IOException {
        byte[] bytes=source.readNBytes(MAX_BYTES+1);
        if (bytes.length>MAX_BYTES) throw new InvalidDocumentException("待识别单张图像不能超过 12 MiB");
        try (var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new InvalidDocumentException("图片无法识别");
            var reader=readers.next();
            try {
                reader.setInput(stream);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if (w<1 || h<1 || w>20000 || h>20000 || (long)w*h>16_000_000) {
                    throw new InvalidDocumentException("图片像素超限");
                }
                var original=reader.read(0);
                double ratio=Math.min(1,1600d/Math.max(w,h));
                if (ratio==1) {
                    try { return interpret(original,true); }
                    finally { original.flush(); }
                }
                var smaller=new BufferedImage(Math.max(1,(int)(w*ratio)),Math.max(1,(int)(h*ratio)),BufferedImage.TYPE_INT_RGB);
                var g=smaller.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(original,0,0,smaller.getWidth(),smaller.getHeight(),null);
                    return interpret(smaller,true);
                } finally {
                    g.dispose();
                    original.flush();
                    smaller.flush();
                }
            } finally {
                reader.dispose();
            }
        }
    }

    private String interpret(BufferedImage image,boolean transcribe) throws IOException {
        if (++calls>MAX_PICTURES) throw new InvalidDocumentException("单次处理图像超过 50 张，请分卷上传");
        try (var output=new ByteArrayOutputStream()) {
            if (!ImageIO.write(image,"png",output) || output.size()>MAX_BYTES) throw new InvalidDocumentException("无法转换图片");
            byte[] bytes=output.toByteArray();
            before.run();
            var text=new StringBuilder();
            if (transcribe && settings.ocrModelId()!=null) text.append(models.image(settings.ocrModelId(),true,bytes));
            if (settings.visionModelId()!=null) {
                if (!text.isEmpty()) text.append("\n\n");
                text.append("图像描述（模型生成）\n").append(models.image(settings.visionModelId(),false,bytes));
            }
            return text.toString().strip();
        }
    }
}
