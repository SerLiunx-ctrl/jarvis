package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;

import java.nio.file.Path;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 按工作表提取 Excel 单元格显示值、表头和用于定位原文的单元格范围。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
final class KnowledgeSpreadsheetReader {

    static final int MAX_CELLS = 300_000;
    private static final int MAX_MERGED_REGIONS = 4_096;
    private static final int MAX_HEADER_ROWS = 8;

    private KnowledgeSpreadsheetReader() {
    }

    static void read(Path file, String format, int chunkSize, Consumer<TableText> consumer) {
        read(file,format,chunkSize,0,"",consumer);
    }

    static void read(Path file,String format,int chunkSize,int headerRows,String joinColumn,Consumer<TableText> consumer) {
        var join=new RelatedRows(headerRows,joinColumn);
        withWorkbook(file, format, workbook -> {
            var formatter = formatter();
            int budget = MAX_CELLS;
            for (Sheet sheet : workbook) {
                budget = readSheet(sheet, formatter, chunkSize, budget, consumer,join);
            }
            return null;
        });
    }

    static DataFormatter formatter() {
        var formatter = new DataFormatter(Locale.SIMPLIFIED_CHINESE);
        formatter.setUseCachedValuesForFormulaCells(true);
        return formatter;
    }

    static <T> T withWorkbook(Path file, String format, Function<Workbook, T> operation) {
        try {
            if ("XLSX".equals(format)) {
                KnowledgeOfficeArchive.validate(file, format);
            }
            try (var workbook = WorkbookFactory.create(file.toFile(), null, true)) {
                if ("XLS".equals(format) != (workbook instanceof HSSFWorkbook)) {
                    throw new InvalidDocumentException("文档内容与 " + format + " 格式不符");
                }
                return operation.apply(workbook);
            }
        } catch (InvalidDocumentException exception) {
            throw exception;
        } catch (EncryptedDocumentException exception) {
            throw new InvalidDocumentException("Excel 文档已加密，无法建立索引");
        } catch (IOException | RuntimeException exception) {
            throw new InvalidDocumentException(format + " 文档损坏或无法提取表格");
        }
    }

    private static int readSheet(Sheet sheet, DataFormatter formatter, int chunkSize, int budget,
                                 Consumer<TableText> consumer,RelatedRows join) {
        if (sheet.getNumMergedRegions() > MAX_MERGED_REGIONS) {
            throw new InvalidDocumentException("Excel 工作表的合并区域过多");
        }
        var merges = sheet.getMergedRegions().stream().sorted(Comparator.comparingInt(CellRangeAddress::getFirstRow)).toList();
        var openMerges = new ArrayList<CellRangeAddress>();
        var table = new ArrayList<SheetRow>();
        int nextMerge = 0;
        for (Row row : sheet) {
            int number = row.getRowNum();
            budget -= row.getPhysicalNumberOfCells();
            checkBudget(budget);
            var values = new TreeMap<Integer, CellValue>();
            for (Cell cell : row) {
                String content = cellText(cell, formatter);
                if (!content.isBlank()) {
                    values.put(cell.getColumnIndex(), new CellValue(content, cell.getCellType() == CellType.STRING));
                }
            }
            if (!table.isEmpty() && (values.isEmpty() || table.getLast().number() + 1 < number)) {
                emitTable(sheet.getSheetName(), table, chunkSize, consumer,join);
                table.clear();
            }
            if (values.isEmpty()) {
                continue;
            }

            while (nextMerge < merges.size() && merges.get(nextMerge).getFirstRow() <= number) {
                openMerges.add(merges.get(nextMerge++));
            }
            openMerges.removeIf(merge -> merge.getLastRow() < number);
            budget -= openMerges.size();
            checkBudget(budget);
            boolean mayBeHeader = table.size() < MAX_HEADER_ROWS;
            Map<Integer, CellValue> headings = mayBeHeader ? new TreeMap<>(values) : Map.of();
            boolean horizontalMerge = false;
            int lastColumn = values.lastKey();
            for (var merge : openMerges) {
                int start = merge.getFirstColumn();
                int end = merge.getLastColumn();
                Row origin = sheet.getRow(merge.getFirstRow());
                Cell cell = origin == null ? null : origin.getCell(start);
                String content = cellText(cell, formatter);
                if (content.isBlank()) {
                    continue;
                }
                var value = new CellValue(content, cell.getCellType() == CellType.STRING);
                values.putIfAbsent(start, value);
                lastColumn = Math.max(lastColumn, end);
                if (value.label() && mayBeHeader) {
                    horizontalMerge |= end > start;
                    budget -= end - start + 1;
                    checkBudget(budget);
                    for (int column = start; column <= end; column++) {
                        headings.putIfAbsent(column, value);
                    }
                }
            }
            table.add(new SheetRow(number, lastColumn, values, headings, horizontalMerge));
        }
        emitTable(sheet.getSheetName(), table, chunkSize, consumer,join);
        return budget;
    }

    static String cellText(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        if (cell instanceof XSSFCell xssf && cell.getCellType() == CellType.FORMULA && xssf.getRawValue() == null) {
            return "公式 " + cell.getCellFormula();
        }
        return formatter.formatCellValue(cell).replace("\0", "").strip();
    }

    private static void checkBudget(int budget) {
        if (budget < 0) {
            throw new InvalidDocumentException("Excel 单元格数量超过索引上限");
        }
    }

    private static void emitTable(String name, List<SheetRow> rows, int chunkSize, Consumer<TableText> consumer,RelatedRows join) {
        if (rows.isEmpty()) {
            return;
        }
        int headerRows = 0;
        var columns = new TreeMap<Integer, String>();
        // 保留表头行本身，同时将列名附到后续数据值上。
        while (headerRows < Math.min(join.headerRows==0?4:Math.min(MAX_HEADER_ROWS,join.headerRows), rows.size() - 1)) {
            var row = rows.get(headerRows);
            boolean labelsOnly = row.values().values().stream().allMatch(CellValue::label);
            if (join.headerRows==0 && !labelsOnly && !row.horizontalMerge()) {
                break;
            }
            row.headings().forEach((column, value) -> {
                if (join.headerRows>0 || value.label()) {
                    columns.merge(column, value.text(), (parent, child) -> parent.equals(child) ? parent : parent + " > " + child);
                }
            });
            headerRows++;
            if (join.headerRows==0 && !row.horizontalMerge()) {
                break;
            }
        }

        Integer joinKey=join.column.isBlank()?null:columns.entrySet().stream()
                .filter(e->e.getValue().equals(join.column) || e.getValue().endsWith(" > "+join.column))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        var batch = new RowBatch(name, consumer);
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            Map<Integer, String> labels = index < headerRows ? Map.of() : columns;
            String content = row.values().entrySet().stream()
                    .map(cell -> labels.getOrDefault(cell.getKey(), CellReference.convertNumToColString(cell.getKey()))
                            + "：" + cell.getValue().text())
                    .collect(Collectors.joining(" | "));
            if (joinKey!=null && index>=headerRows && row.values().containsKey(joinKey)) {
                content=join.attach(name,row.number()+1,row.values().get(joinKey).text(),content);
            }
            batch.add(row, content, chunkSize);
        }
        batch.flush();
    }

    // 以首个声明关联键的工作表为主表，重复键永不猜测关联。
    private static final class RelatedRows {
        private final int headerRows;
        private final String column;
        private final Map<String,String> master=new java.util.HashMap<>();
        private String sheet;
        private long characters;

        private RelatedRows(int headerRows,String column) {
            this.headerRows=headerRows;
            this.column=column.strip();
        }

        String attach(String name,int row,String key,String value) {
            if (sheet==null) sheet=name;
            if (sheet.equals(name)) {
                characters+=(long)value.length()+key.length();
                if (characters>8*1024*1024) throw new InvalidDocumentException("Excel 关联主表过大，请拆分工作簿");
                master.merge(key,name+" 第 "+row+" 行："+value,(first,next)->"");
                return value;
            }
            String related=master.get(key);
            return related==null || related.isEmpty()?value:value+" | 关联 "+related;
        }
    }

    record TableText(String sheetName, String cellRange, String content) {
    }

    private record CellValue(String text, boolean label) {
    }

    private record SheetRow(int number, int lastColumn, TreeMap<Integer, CellValue> values,
                            Map<Integer, CellValue> headings, boolean horizontalMerge) {
    }

    private static final class RowBatch {
        private final String sheetName;
        private final Consumer<TableText> consumer;
        private final StringBuilder text = new StringBuilder();
        private int length;
        private int firstRow;
        private int lastRow;
        private int firstColumn;
        private int lastColumn;

        private RowBatch(String sheetName, Consumer<TableText> consumer) {
            this.sheetName = sheetName;
            this.consumer = consumer;
        }

        private void add(SheetRow row, String content, int chunkSize) {
            int rowLength = content.codePointCount(0, content.length());
            if (!text.isEmpty() && length + 1L + rowLength > chunkSize) {
                flush();
            }
            if (text.isEmpty()) {
                firstRow = row.number();
                firstColumn = row.values().firstKey();
                lastColumn = row.lastColumn();
            } else {
                text.append('\n');
                length++;
                firstColumn = Math.min(firstColumn, row.values().firstKey());
                lastColumn = Math.max(lastColumn, row.lastColumn());
            }
            lastRow = row.number();
            length += rowLength;
            text.append(content);
        }

        private void flush() {
            if (!text.isEmpty()) {
                String range = new CellRangeAddress(firstRow, lastRow, firstColumn, lastColumn).formatAsString();
                consumer.accept(new TableText(sheetName, range, text.toString()));
                text.setLength(0);
                length = 0;
            }
        }
    }
}
