package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery;
import com.serliunx.langchain.knowledge.dto.SpreadsheetResult;
import com.serliunx.langchain.knowledge.dto.WordPreview;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentInput;
import com.serliunx.langchain.knowledge.index.KnowledgeOfficePreview;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeFileService;
import com.serliunx.langchain.knowledge.service.OfficePreviewService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * 使用文件下载的账号归属校验，限制读取大小并转换 Office 解析异常。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class OfficePreviewServiceImpl implements OfficePreviewService {

    private final KnowledgeFileService files;
    private final int limit;

    OfficePreviewServiceImpl(KnowledgeFileService files,
                             @Value("${spring.servlet.multipart.max-file-size:200MB}") DataSize limit) {
        this.files = files;
        this.limit = KnowledgeDocumentInput.limit(limit);
    }

    /** 预览本账号持有的 Word 文件。{@inheritDoc} */
    @Override
    public WordPreview word(UUID owner, UUID fileId, Integer version) {
        return read(owner, fileId, version, Set.of("DOC", "DOCX", "PPT", "PPTX"), KnowledgeOfficePreview::word);
    }

    /** 返回本账号表格文件中的匹配数据和统计。{@inheritDoc} */
    @Override
    public SpreadsheetResult spreadsheet(UUID owner, SpreadsheetQuery query, Integer version) {
        return read(owner, query.fileId(), version, Set.of("XLS", "XLSX"),
                (file, format) -> KnowledgeOfficePreview.spreadsheet(file, format, query));
    }

    private <T> T read(UUID owner, UUID id, Integer version, Set<String> formats, BiFunction<Path, String, T> parser) {
        if (id == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "文件标识不能为空");
        }
        var download = files.openDownload(owner, id, version);
        try (var content = download.content()) {
            String name = download.fileName();
            String format = name.substring(name.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
            if (!formats.contains(format)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, KnowledgeDocumentApiCode.UNSUPPORTED_FORMAT,
                        "预览方式与文件格式不符");
            }
            return KnowledgeDocumentInput.withFile(content, limit, file -> parser.apply(file, format));
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE, "无法读取文件");
        } catch (InvalidDocumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, KnowledgeDocumentApiCode.INVALID_FILE, exception.getMessage());
        }
    }
}
