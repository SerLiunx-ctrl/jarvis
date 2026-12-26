package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery;
import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery.Filter;
import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery.Operator;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 检查原始行定位、跨页求和、列投影和保存的公式结果。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class KnowledgeOfficePreviewTest {
    @Test
    void filtersBeforePaginationAndUsesCachedNumbers() throws IOException {
        for (var format : List.of("XLS", "XLSX")) {
            var bytes = fixture(format);
            var query = new SpreadsheetQuery(null, "报价", List.of("C", "A"), List.of(
                    new Filter("A", Operator.CONTAINS, "jarvis"), new Filter("C", Operator.GTE, "10")),
                    "C", 11, null, 1);
            var result = KnowledgeOfficePreview.spreadsheet(bytes, format, query);
            assertThat(result.sheets()).containsExactly("首页", "报价");
            assertThat(result.columns()).containsExactly("C", "A");
            assertThat(result.rows().page()).isEqualTo(2);
            assertThat(result.rows().total()).isEqualTo(2);
            assertThat(result.rows().records().getFirst().number()).isEqualTo(11);
            assertThat(result.rows().records().getFirst().cells()).containsExactly("15", "Jarvis");
            assertThat(result.numericCount()).isEqualTo(2);
            assertThat(result.sum()).isEqualTo("27");
            var empty = new SpreadsheetQuery(null, "报价", null, null, "C", null, 100, 20);
            var summary = KnowledgeOfficePreview.spreadsheet(bytes, format, empty);
            assertThat(summary.rows().total()).isEqualTo(5);
            assertThat(summary.rows().records()).isEmpty();
            assertThat(summary.sum()).isEqualTo("57");
            var invalid = new SpreadsheetQuery(null, "报价", List.of("D"), null, null, null, 1, 20);
            assertThatThrownBy(() -> KnowledgeOfficePreview.spreadsheet(bytes, format, invalid))
                    .hasMessageContaining("所选列不存在");
        }
    }

    @Test
    void resolvesChineseHeadersMatchesFormattedCodesAndComparesInclusiveDates() throws IOException {
        for (String format : List.of("XLS", "XLSX")) {
            var out = new ByteArrayOutputStream();
            try (Workbook book = "XLS".equals(format) ? new HSSFWorkbook() : new XSSFWorkbook()) {
                book.createSheet("首页").createRow(0).createCell(0).setCellValue("第一页");
                var sheet = book.createSheet("华东销售");
                var header = sheet.createRow(1);
                header.createCell(0).setCellValue("商品编码");
                header.createCell(1).setCellValue("日期");
                header.createCell(2).setCellValue("含税金额");
                var code = book.createCellStyle();
                code.setDataFormat(book.createDataFormat().getFormat("00000"));
                var date = book.createCellStyle();
                date.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd"));
                for (int i = 0; i < 3; i++) {
                    var row = sheet.createRow(5 + i);
                    var number = row.createCell(0);
                    if (i == 0) {
                        number.setCellValue("00123");
                    } else {
                        number.setCellValue(123);
                        number.setCellStyle(code);
                    }
                    row.createCell(1).setCellValue(LocalDate.of(2026, 12, 21 + i));
                    row.getCell(1).setCellStyle(date);
                    row.createCell(2).setCellValue(new double[]{0.1, 0.2, 99}[i]);
                }
                book.write(out);
            }
            var data = out.toByteArray();
            var query = new SpreadsheetQuery(null, "华东销售", List.of("日期", "商品编码", "含税金额"),
                    List.of(new Filter("商品编码", Operator.EQUALS, "00123"),
                            new Filter("日期", Operator.DATE_FROM, "2026-12-21"),
                            new Filter("日期", Operator.DATE_TO, "2026-12-22")),
                    "含税金额", null, 1, 20);
            var result = KnowledgeOfficePreview.spreadsheet(data, format, query);
            assertThat(result.sheetName()).isEqualTo("华东销售");
            assertThat(result.availableColumns()).containsEntry("C", "含税金额");
            assertThat(result.columns()).containsExactly("B", "A", "C");
            assertThat(result.rows().total()).isEqualTo(2);
            assertThat(result.rows().records().getFirst().cells()).containsExactly("2026-12-21", "00123", "0.1");
            assertThat(result.rows().records().getLast().cells()).containsExactly("2026-12-22", "00123", "0.2");
            assertThat(result.sum()).isEqualTo("0.3");
            var dates = new SpreadsheetQuery(null, "华东销售", null,
                    List.of(new Filter("日期", Operator.DATE_EQUALS, "2026-12-23")), "日期", null, 1, 20);
            var selected = KnowledgeOfficePreview.spreadsheet(data, format, dates);
            assertThat(selected.rows().total()).isEqualTo(1);
            assertThat(selected.numericCount()).isZero();
            assertThat(selected.sum()).isEqualTo("0");
            var first = new SpreadsheetQuery(null, null, null, null, null, null, null, null);
            assertThat(KnowledgeOfficePreview.spreadsheet(data, format, first).rows().records().getFirst().cells())
                    .containsExactly("第一页");
        }
    }

    private byte[] fixture(String format) throws IOException {
        try (Workbook book = "XLS".equals(format) ? new HSSFWorkbook() : new XSSFWorkbook()) {
            book.createSheet("首页");
            var sheet = book.createSheet("报价");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("产品");
            header.createCell(2).setCellValue("金额");
            for (int index : new int[]{2, 8, 10, 18}) {
                var row = sheet.createRow(index);
                row.createCell(0).setCellValue(index == 18 ? "其他" : "Jarvis");
                row.createCell(1).setCellValue(index / 2);
                row.createCell(2).setCellFormula("B" + (index + 1) + "*3");
            }
            book.getCreationHelper().createFormulaEvaluator().evaluateAll();
            var out = new ByteArrayOutputStream();
            book.write(out);
            return out.toByteArray();
        }
    }
}
