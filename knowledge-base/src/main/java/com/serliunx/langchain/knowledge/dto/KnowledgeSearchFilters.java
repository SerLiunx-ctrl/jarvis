package com.serliunx.langchain.knowledge.dto;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 规范化检索的文档、文件标签、格式和引用创建时间筛选。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "同一字段任一匹配，字段之间同时匹配，空数组解除该项默认筛选")
public record KnowledgeSearchFilters(
        @Schema(description = "知识库文档引用标识，最多 100 项") List<UUID> documentIds,
        @Schema(description = "原文件标签，最多 100 项") List<String> tags,
        @Schema(description = "文档格式，如 PDF、DOCX、MARKDOWN") List<String> formats,
        @Schema(description = "文档加入知识库的起始时间，含边界") OffsetDateTime from,
        @Schema(description = "文档加入知识库的截止时间，不含边界") OffsetDateTime to,
        @Schema(description = "文档自定义属性，按键值精确匹配，多个条件须同时满足") Map<String,String> metadata) {

    /** 兼容未设置自定义属性的筛选。 */
    public KnowledgeSearchFilters(List<UUID> documentIds, List<String> tags, List<String> formats,
                                  OffsetDateTime from, OffsetDateTime to) {
        this(documentIds, tags, formats, from, to, null);
    }

    /** 校验并固定属性顺序，确保相同条件复用缓存。 */
    public static Map<String,String> normalizeMetadata(Map<String,String> fields) {
        if (fields == null || fields.isEmpty()) return Map.of();
        if (fields.size()>32) throw invalid("最多允许 32 个文档属性");
        var result = new TreeMap<String,String>();
        fields.forEach((key,value) -> {
            if (key == null || key.isBlank() || key.length()>64 || key.indexOf(0)>=0
                    || value == null || value.isBlank() || value.length()>512 || value.indexOf(0)>=0
                    || result.put(key.strip(),value.strip()) != null) throw invalid("属性名或属性值无效，不能留空或重复");
        });
        return java.util.Collections.unmodifiableMap(result);
    }

    /** 将属性作为一个 JSON 绑定值传给数据库。 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String metadataJson() {
        return MetadataJson.MAPPER.writeValueAsString(metadata);
    }

    private static final class MetadataJson {
        private static final tools.jackson.databind.ObjectMapper MAPPER = new tools.jackson.databind.ObjectMapper();
    }

    private static final Set<String> FORMATS = Set.of("TXT", "MARKDOWN", "DOC", "DOCX", "XLS", "XLSX", "PDF", "PNG", "JPEG", "PPT", "PPTX", "CSV", "JSON", "XML", "HTML");
    public static final KnowledgeSearchFilters EMPTY = new KnowledgeSearchFilters(List.of(), List.of(), List.of(), null, null);

    /**
     * 按字段覆盖默认筛选，去除重复值并检查时间区间。
     *
     * @param override 本次请求中的筛选条件
     * @return 缓存键和数据库查询共用的规范化条件
     * @throws ApiException 列表或区间无效时抛出
     */
    public KnowledgeSearchFilters resolve(KnowledgeSearchFilters override) {
        var f = override == null ? this : override;
        var ids = Objects.requireNonNullElse(f.documentIds, documentIds);
        var labels = normalize(Objects.requireNonNullElse(f.tags, tags));
        var types = normalize(Objects.requireNonNullElse(f.formats, formats)).stream()
                .map(format -> format.toUpperCase(Locale.ROOT)).distinct().sorted().toList();
        var start = f.from == null ? from : f.from;
        var end = f.to == null ? to : f.to;
        if (!FORMATS.containsAll(types)) throw invalid("文档格式无效");
        if (ids.size() > 100 || ids.stream().anyMatch(Objects::isNull)) {
            throw invalid("文档标识不能为空，且最多提供 100 个");
        }
        if (start != null && end != null && !start.isBefore(end)) {
            throw invalid("开始时间须早于截止时间");
        }
        return new KnowledgeSearchFilters(ids.stream().distinct().sorted().toList(), labels, types,
                start == null ? null : start.withOffsetSameInstant(ZoneOffset.UTC),
                end == null ? null : end.withOffsetSameInstant(ZoneOffset.UTC),
                normalizeMetadata(f.metadata == null ? metadata : f.metadata));
    }

    private static List<String> normalize(List<String> values) {
        if (values.size() > 100 || values.stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 128 || v.indexOf('\0') >= 0)) {
            throw invalid("标签和格式分别最多 100 项，每项为 1 至 128 个有效字符");
        }
        return values.stream().map(String::strip).distinct().sorted().toList();
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }
}
