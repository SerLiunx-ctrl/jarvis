package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery;
import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery.Filter;
import com.serliunx.langchain.knowledge.dto.SpreadsheetResult;
import com.serliunx.langchain.knowledge.dto.WordPreview;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import static com.serliunx.langchain.knowledge.index.KnowledgeSpreadsheetReader.cellText;

/**
 * 复用索引的 Office 文件校验和显示值规则，按行检索原表，不执行上传文件中的公式。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class KnowledgeOfficePreview {

    private static final int MAX_CHARACTERS = 8 * 1024 * 1024;
    private static final int MAX_COLUMNS = 64;

    private KnowledgeOfficePreview() {
    }

    /**
     * 解析 Word 字节为安全的纯文字段落。
     *
     * @param bytes 原文件
     * @param format DOC 或 DOCX
     * @return 按顺序排列的内容块
     */
    public static WordPreview word(byte[] bytes, String format) {
        return KnowledgeDocumentInput.withBytes(bytes, file -> word(file, format));
    }

    /** 使用只读临时文件解析 Word，避免将原件一次性保存在内存中。 */
    public static WordPreview word(Path file, String format) {
        var blocks = new ArrayList<WordPreview.Block>();
        if ("PPT".equals(format) || "PPTX".equals(format)) {
            AdditionalDocumentReader.read(file,format,com.serliunx.langchain.knowledge.dto.Processing.Rules.defaults(1200,180),slide->{
                blocks.add(new WordPreview.Block("第 "+slide.page()+" 页 · "+slide.heading(),1));
                blocks.add(new WordPreview.Block(slide.value(),0));
            });
            return new WordPreview(blocks);
        }
        int[] budget = {MAX_CHARACTERS};
        KnowledgeWordDocumentReader.read(file, format, block -> {
            budget[0] -= block.content().length();
            if (budget[0] < 0 || blocks.size() >= 100_000) {
                throw invalid("Word 正文字数或段落数超过预览限制");
            }
            blocks.add(new WordPreview.Block(block.content(), block.headingLevel()));
        });
        return new WordPreview(blocks);
    }

    /**
     * 选择工作表并检索，先过滤和统计全部有效行，再构造指定页的显示值。
     *
     * @param bytes 原文件
     * @param format XLS 或 XLSX
     * @param query 列、筛选和定位参数
     * @return 工作表元信息、行分页与数值合计
     */
    public static SpreadsheetResult spreadsheet(byte[] bytes, String format, SpreadsheetQuery query) {
        return KnowledgeDocumentInput.withBytes(bytes, file -> spreadsheet(file, format, query));
    }

    /** 使用只读临时文件查询 Excel 工作表并返回指定页。 */
    public static SpreadsheetResult spreadsheet(Path file, String format, SpreadsheetQuery query) {
        var page = new PageQuery(query.page() == null ? 1 : query.page(), query.size() == null ? 20 : query.size());
        if (query.columns() != null && query.columns().size() > MAX_COLUMNS
                || query.filters() != null && query.filters().size() > 8
                || query.locateRow() != null && query.locateRow() < 1) {
            throw invalid("最多选择 64 列、8 个筛选条件，行号从 1 开始");
        }
        return KnowledgeSpreadsheetReader.withWorkbook(file, format, workbook -> search(workbook, query, page));
    }

    private static SpreadsheetResult search(Workbook workbook, SpreadsheetQuery query, PageQuery page) {
        var names = IntStream.range(0, workbook.getNumberOfSheets()).mapToObj(workbook::getSheetName).toList();
        if (names.isEmpty() || query.sheetName() != null && !names.contains(query.sheetName())) {
            throw invalid("工作表不存在");
        }
        var sheet = workbook.getSheet(query.sheetName() == null ? names.getFirst() : query.sheetName());
        var formatter = KnowledgeSpreadsheetReader.formatter();
        var populatedRows = new ArrayList<Row>();
        var labels = new TreeMap<Integer, String>();
        int cells = 0;
        int characters = 0;
        for (Row row : sheet) {
            boolean populated = false;
            for (Cell cell : row) {
                String value = cellText(cell, formatter);
                characters += value.length();
                if (++cells > KnowledgeSpreadsheetReader.MAX_CELLS || characters > MAX_CHARACTERS) {
                    throw invalid("Excel 工作表内容超过预览限制");
                }
                if (!value.isBlank()) {
                    populated = true;
                    if (!labels.containsKey(cell.getColumnIndex())) {
                        String label = populatedRows.isEmpty() && cell.getCellType() == CellType.STRING ? value : "";
                        labels.put(cell.getColumnIndex(), label.substring(0, Math.min(80, label.length())));
                    }
                }
            }
            if (populated) {
                populatedRows.add(row);
            }
        }
        var available = new LinkedHashMap<String, String>();
        labels.forEach((index, label) -> available.put(CellReference.convertNumToColString(index), label));
        var columns = query.columns() == null || query.columns().isEmpty()
                ? available.keySet().stream().limit(MAX_COLUMNS).toList()
                : query.columns().stream().map(column -> resolve(column, available)).toList();
        if (columns.stream().distinct().count() != columns.size()) {
            throw invalid("所选列重复");
        }
        var tests = query.filters() == null ? List.<Predicate<Row>>of()
                : query.filters().stream().map(filter -> predicate(filter, formatter, available)).toList();
        int aggregate = query.sumColumn() == null ? -1
                : CellReference.convertColStringToIndex(resolve(query.sumColumn(), available));
        var found = new ArrayList<Row>();
        int number = page.page();
        int count = 0;
        BigDecimal sum = BigDecimal.ZERO;
        for (var row : populatedRows) {
            if (!tests.stream().allMatch(filter -> filter.test(row))) {
                continue;
            }
            if (query.locateRow() != null && row.getRowNum() + 1 == query.locateRow()) {
                number = 1 + found.size() / page.size();
            }
            found.add(row);
            if (aggregate >= 0) {
                BigDecimal value = numeric(row.getCell(aggregate));
                if (value != null) {
                    sum = sum.add(value);
                    count++;
                }
            }
        }
        var indexes = columns.stream().map(CellReference::convertColStringToIndex).toList();
        var records = found.stream().skip((number - 1L) * page.size()).limit(page.size())
                .map(row -> new SpreadsheetResult.Row(row.getRowNum() + 1, indexes.stream()
                        .map(i -> cellText(row.getCell(i), formatter)).toList())).toList();
        return new SpreadsheetResult(names, sheet.getSheetName(), available, columns,
                new PageResult<>(records, number, page.size(), found.size()), count,
                aggregate < 0 ? null : sum.stripTrailingZeros().toPlainString());
    }

    private static Predicate<Row> predicate(Filter filter, DataFormatter formatter, Map<String, String> available) {
        if (filter == null || filter.operator() == null) {
            throw invalid("请选择筛选方式");
        }
        int index = CellReference.convertColStringToIndex(resolve(filter.column(), available));
        String value = filter.value() == null ? "" : filter.value().strip().toLowerCase(Locale.ROOT);
        var operator = filter.operator();
        if (operator == SpreadsheetQuery.Operator.EMPTY || operator == SpreadsheetQuery.Operator.NOT_EMPTY) {
            return row -> cellText(row.getCell(index), formatter).isBlank() == (operator == SpreadsheetQuery.Operator.EMPTY);
        }
        if (value.isBlank() || value.length() > 256) {
            throw invalid("筛选值长度须为 1 至 256 个字符");
        }
        if (operator == SpreadsheetQuery.Operator.CONTAINS) {
            return row -> cellText(row.getCell(index), formatter).toLowerCase(Locale.ROOT).contains(value);
        }
        if (operator == SpreadsheetQuery.Operator.EQUALS) {
            return row -> cellText(row.getCell(index), formatter).equalsIgnoreCase(value);
        }
        if (operator == SpreadsheetQuery.Operator.DATE_FROM || operator == SpreadsheetQuery.Operator.DATE_TO
                || operator == SpreadsheetQuery.Operator.DATE_EQUALS) {
            LocalDate expected;
            try {
                expected = LocalDate.parse(value);
            } catch (DateTimeParseException exception) {
                throw invalid("日期条件须为有效的 yyyy-MM-dd 日期");
            }
            return row -> {
                Cell cell = row.getCell(index);
                if (!isNumber(cell) || !DateUtil.isCellDateFormatted(cell)) {
                    return false;
                }
                LocalDate actual = cell.getLocalDateTimeCellValue().toLocalDate();
                return switch (operator) {
                    case DATE_FROM -> !actual.isBefore(expected);
                    case DATE_TO -> !actual.isAfter(expected);
                    default -> actual.equals(expected);
                };
            };
        }
        if (!value.matches("[+-]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)")) {
            throw invalid("大小比较的筛选值须为数字");
        }
        var expected = new BigDecimal(value);
        return row -> {
            var actual = numeric(row.getCell(index));
            if (actual == null) {
                return false;
            }
            int comparison = actual.compareTo(expected);
            return switch (operator) {
                case GT -> comparison > 0;
                case GTE -> comparison >= 0;
                case LT -> comparison < 0;
                case LTE -> comparison <= 0;
                default -> false;
            };
        };
    }

    private static BigDecimal numeric(Cell cell) {
        return isNumber(cell) && !DateUtil.isCellDateFormatted(cell)
                ? BigDecimal.valueOf(cell.getNumericCellValue()) : null;
    }

    private static boolean isNumber(Cell cell) {
        if (cell == null || cell instanceof XSSFCell xssf && xssf.getRawValue() == null) {
            return false;
        }
        var type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return type == CellType.NUMERIC;
    }

    private static String resolve(String field, Map<String, String> available) {
        if (field == null || field.isBlank()) {
            throw invalid("请选择列");
        }
        if (available.containsKey(field)) {
            return field;
        }
        var matches = available.entrySet().stream().filter(entry -> entry.getValue().equals(field))
                .map(Map.Entry::getKey).limit(2).toList();
        if (matches.size() != 1) {
            throw invalid("所选列不存在或表头重复，请使用原表列字母");
        }
        return matches.getFirst();
    }

    private static InvalidDocumentException invalid(String message) {
        return new InvalidDocumentException(message);
    }
}
