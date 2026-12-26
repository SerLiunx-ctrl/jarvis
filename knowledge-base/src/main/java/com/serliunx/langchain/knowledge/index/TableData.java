package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.TableAnalysis.Field;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * 按原始行列读取可见的 Excel 数据并识别表头、数据类型及原始显示值。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
record TableData(UUID documentId, List<String> sheets, String name, int header, List<Field> fields,
                 List<DataRow> rows, List<String> warnings) {
    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]+)?%?");
    private static final Pattern DATE = Pattern.compile("([0-9]{4})[-/.年]([0-9]{1,2})[-/.月]([0-9]{1,2})日?(?:[ T].*)?");
    private static final int MAX_CHARACTERS = 8 * 1024 * 1024;
    private static final int MAX_COLUMNS = 256;
    private static final int MAX_ROWS = 100_000;

    static TableData read(Path file, String format, UUID id, String name, Integer header) {
        return KnowledgeSpreadsheetReader.withWorkbook(file, format, workbook -> {
            List<String> sheets = IntStream.range(0, workbook.getNumberOfSheets())
                    .filter(i -> !workbook.isSheetHidden(i) && !workbook.isSheetVeryHidden(i))
                    .mapToObj(workbook::getSheetName).toList();
            if (sheets.isEmpty() || name != null && !sheets.contains(name)) throw invalid("请选择可见工作表");
            Sheet sheet = workbook.getSheet(name == null ? sheets.getFirst() : name);
            DataFormatter formatter = KnowledgeSpreadsheetReader.formatter();
            var warnings = new LinkedHashSet<String>();
            var rows = new ArrayList<DataRow>();
            int cells = 0;
            int chars = 0;
            for (Row row : sheet) {
                cells += row.getPhysicalNumberOfCells();
                if (cells > KnowledgeSpreadsheetReader.MAX_CELLS) throw invalid("结构化查询每张工作表最多读取 30 万个单元格");
                if (row.getZeroHeight()) continue;
                var values = new LinkedHashMap<String,Value>();
                for (Cell c : row) {
                    if (sheet.isColumnHidden(c.getColumnIndex())) continue;
                    Value v = value(c, formatter, warnings);
                    if (v.blank()) continue;
                    if ((chars += v.text.length()) > MAX_CHARACTERS) throw invalid("表格文本总量超出查询范围");
                    values.put(column(c.getColumnIndex()), v);
                }
                if (!values.isEmpty()) {
                    if (rows.size() >= MAX_ROWS) throw invalid("单次查询最多读取 10 万个非空行");
                    rows.add(new DataRow(row.getRowNum()+1, values));
                }
            }
            if (rows.isEmpty()) throw invalid("工作表中没有可见数据");
            int heading = header == null ? infer(rows) : header;
            if (heading < 0 || heading > 0 && rows.stream().noneMatch(r -> r.number == heading)) {
                throw invalid("指定表头行不存在或不可见");
            }
            var labels = rows.stream().filter(r -> r.number == heading).findFirst()
                    .map(DataRow::values).orElse(Map.of());
            var types = new TreeMap<String,String>(Comparator.comparingInt(CellReference::convertColStringToIndex));
            labels.keySet().forEach(k -> types.put(k,"EMPTY"));
            rows.removeIf(row -> row.number <= heading);
            for (var row : rows) {
                row.values.forEach((key,v) -> types.merge(key,v.type, (a,b) -> a.equals("EMPTY") || a.equals(b) ? b : "MIXED"));
                if (types.size() > MAX_COLUMNS) throw invalid("单张工作表最多查询 256 个有效列");
            }
            if (types.isEmpty() || types.size() > MAX_COLUMNS) throw invalid("单张工作表需要 1 至 256 个有效列");
            var fields = types.entrySet().stream().map(entry -> {
                String key = entry.getKey();
                String label = labels.containsKey(key) ? labels.get(key).text : key;
                return new Field(key, label.substring(0,Math.min(label.length(),128)), entry.getValue());
            }).toList();
            if (heading == 0) warnings.add("未使用表头，按原列字母查询");
            if (fields.stream().map(f -> norm(f.label())).distinct().count() < fields.size()) {
                warnings.add("存在重复表头，请用列字母指定字段");
            }
            return new TableData(id,sheets,sheet.getSheetName(),heading,fields,rows,List.copyOf(warnings));
        });
    }

    private static int infer(List<DataRow> rows) {
        // 跳过封面标题，优先采用靠前且列数与数据相近的文本行。
        DataRow best = null;
        for (DataRow row : rows.stream().limit(8).toList()) {
            if (!row.values.values().stream().allMatch(v -> v.type.equals("TEXT"))) break;
            if (best == null || row.values.size() > best.values.size()) best = row;
        }
        if (best == null) return 0;
        if (best.values.size() == 1 && rows.stream().limit(8).anyMatch(r -> r.values.size() > 1)) return 0;
        return best.number;
    }

    private static Value value(Cell cell, DataFormatter formatter, Set<String> warnings) {
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            if (cell instanceof XSSFCell x && x.getRawValue() == null) {
                warnings.add("无保存结果的公式按空白处理，未执行任何公式");
                return Value.EMPTY;
            }
            type = cell.getCachedFormulaResultType();
            warnings.add("公式列使用文件中的已保存结果");
        }
        String text = KnowledgeSpreadsheetReader.cellText(cell, formatter);
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                LocalDate date = cell.getLocalDateTimeCellValue().toLocalDate();
                return new Value(text,null,date,"DATE");
            }
            BigDecimal number = BigDecimal.valueOf(cell.getNumericCellValue());
            if (cell instanceof XSSFCell x && x.getRawValue()!=null && x.getRawValue().length()<64) {
                try {
                    var raw = new BigDecimal(x.getRawValue());
                    if (Math.abs((long) raw.scale()) <= 100) number = raw;
                } catch (NumberFormatException ignored) {
                    // 其他数字表示沿用 POI 解析值。
                }
            }
            return new Value(text,number,null,"NUMBER");
        }
        if (type == CellType.BOOLEAN) return new Value(text,null,null,"BOOLEAN");
        if (type == CellType.ERROR) warnings.add("表格中的错误值按文字处理");
        if (text.isBlank()) return Value.EMPTY;
        LocalDate date = date(text);
        BigDecimal number = date == null ? decimal(text) : null;
        return new Value(text,number,date,date != null ? "DATE" : number != null ? "NUMBER" : "TEXT");
    }

    static String norm(String text) {
        return Normalizer.normalize(Objects.toString(text,""),Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }

    static BigDecimal decimal(String text) {
        if (text == null || text.length() > 64) return null;
        String normalized = norm(text).replaceFirst("^[¥$]\\s*","").replaceFirst("元$","");
        if (!NUMBER.matcher(normalized).matches()) return null;
        var n = new BigDecimal(normalized.replace(",","").replace("%",""));
        return normalized.endsWith("%") ? n.movePointLeft(2) : n;
    }

    static LocalDate date(String text) {
        if (text == null || text.length() > 64) return null;
        var m = DATE.matcher(norm(text));
        if (!m.matches()) return null;
        try {
            return LocalDate.of(Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)));
        } catch (java.time.DateTimeException ignored) {
            return null;
        }
    }

    static InvalidDocumentException invalid(String message) {
        return new InvalidDocumentException(message);
    }

    String resolve(String field) {
        String requested = norm(field);
        if (requested.isEmpty()) throw invalid("请指定字段名或列字母");
        for (var f : fields) {
            if (f.key().equalsIgnoreCase(requested)) return f.key();
        }
        var matches = fields.stream().filter(f -> norm(f.label()).equals(requested)).toList();
        if (matches.size()!=1) throw invalid("字段“"+field+"”不存在或表头重复，请改用列字母");
        return matches.getFirst().key();
    }

    String label(String key) {
        return fields.stream().filter(f -> f.key().equals(key)).findFirst().map(Field::label).orElse(key);
    }

    private static String column(int n) {
        return CellReference.convertNumToColString(n);
    }

    record Value(String text, BigDecimal number, LocalDate date, String type) {
        static final Value EMPTY = new Value("",null,null,"EMPTY");

        boolean blank() {
            return type.equals("EMPTY");
        }

        String canonical() {
            if (date!=null) return date.toString();
            if (number!=null && !text.matches("0\\d+")) return number.stripTrailingZeros().toPlainString();
            return text.strip();
        }
    }

    record DataRow(int number, Map<String,Value> values) {
        Value at(String key) {
            return values.getOrDefault(key,Value.EMPTY);
        }

        String range() {
            int min = Integer.MAX_VALUE;
            int max = 0;
            for (String key : values.keySet()) {
                int i = CellReference.convertColStringToIndex(key);
                min = Math.min(min,i);
                max = Math.max(max,i);
            }
            return column(min)+number+":"+column(max)+number;
        }
    }
}
