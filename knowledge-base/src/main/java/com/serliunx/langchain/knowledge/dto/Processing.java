package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 定义知识库解析策略、用户模板、敏感检测概览与单个原件的校正记录。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class Processing {
    private Processing() {}

    @Schema(name="ProcessingRules", description="知识库解析规则，清洗在切片及向量化之前执行")
    public record Rules(
            @Schema(description="敏感项处理，WARN 仅提示，MASK 脱敏，BLOCK 拦截，REVIEW 全部先审")
            String sensitiveMode,
            @Schema(description="合并行内多余空格和制表符") boolean normalizeSpace,
            @Schema(description="逐行删除匹配文本，最多 8 条受限正则") List<String> removePatterns,
            @Schema(description="CSV、JSON、XML 参与索引的字段名称，空数组代表全部") List<String> fields,
            @Schema(description="PDF 略过重复页眉页脚") boolean removeMargins,
            @Schema(description="PDF 按位置读取模式，NORMAL、AUTO 或 TWO") String pdfColumns,
            @Schema(description="Excel 指定表头行数，0 自动，最多 8") int headerRows,
            @Schema(description="Excel 跨工作表等值关联列名，留空关闭") String joinColumn,
            @Schema(description="提取幻灯片备注") boolean slideNotes,
            @Schema(description="知识库默认切片字符数") int chunkSizeCharacters,
            @Schema(description="知识库默认重叠字符数") int chunkOverlapCharacters) {

        /** 未使用配置的库保留原有文本布局。 */
        public static Rules defaults(int size, int overlap) {
            return new Rules("WARN",false,List.of(),List.of(),false,"NORMAL",0,"",true,size,overlap);
        }
    }

    @Schema(description="当前解析策略")
    public record Settings(@Schema(description="知识库标识") UUID knowledgeBaseId,
                           @Schema(description="当前版本标识，保存时原样传入") UUID revision,
                           @Schema(description="当前默认规则") Rules rules) {}

    @Schema(name="ProcessingTemplate", description="可用于其他知识库的解析模板")
    public record Template(@Schema(description="模板标识，新增时留空") UUID templateId,
                           @Schema(description="模板名称") String name,
                           @Schema(description="模板规则") Rules rules) {}

    @Schema(name="ProcessingReport", description="本库文档的解析检测结果，未记录原文敏感值")
    public record Report(@Schema(description="文档标识") UUID documentId,
                         @Schema(description="文件名") String fileName,
                         @Schema(description="当前文件版本") int version,
                         @Schema(description="文档修订标识") UUID revision,
                         @Schema(description="索引状态") String status,
                         @Schema(description="是否有手工正文") boolean corrected,
                         @Schema(description="敏感类型与出现次数，尚未检测时为空") Map<String,Integer> findings) {}

    @Schema(name="ProcessingDraft", description="单个原件的解析校正草稿")
    public record Draft(@Schema(description="知识库标识") UUID knowledgeBaseId,
                        @Schema(description="文档标识") UUID documentId,
                        @Schema(description="当前文件版本") int version,
                        @Schema(description="读取时的文档修订标识") UUID revision,
                        @Schema(description="当前解析正文，提交 null 时恢复原解析器") String content,
                        @Schema(description="敏感项类型及数量") Map<String,Integer> findings) {}

    @Schema(name="ProcessingDownload",description="批量下载原件")
    public record Download(@Schema(description="所属账号文件标识列表，最多 100 份且合计不超过 100 MiB") List<UUID> fileIds) {}

    @Schema(name="ProcessingZipEntry", description="单个文件的导入结果")
    public record Imported(@Schema(description="包内相对路径") String path,
                           @Schema(description="知识库文档标识") UUID documentId,
                           @Schema(description="导入失败时的原因") String error) {}
}
