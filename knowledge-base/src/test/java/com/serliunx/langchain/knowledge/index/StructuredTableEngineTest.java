package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.TableAnalysis.*;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/**
 * 使用真实 XLS 和 XLSX 验证表格字段、全量聚合、对照、中文问题及边界限制。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class StructuredTableEngineTest {
    private static final UUID ID = UUID.randomUUID();

    @Test
    void recognizesHeaderSkipsHiddenDataAndComputesFullStatisticsBeforePaging() throws Exception {
        var result = query("XLSX","按月份统计销售额，按销售额降序",1,1);
        assertThat(result.headerRow()).isEqualTo(2);
        assertThat(result.sheets()).containsExactly("本月","上月");
        assertThat(result.columns()).extracting(Field::type).containsExactly("TEXT","TEXT","DATE","NUMBER","TEXT");
        assertThat(result.summary().total().value()).isEqualTo("630.3");
        assertThat(result.groups().total()).isEqualTo(2);
        assertThat(result.groups().records()).containsExactly(new Group("2026-12","600.3",2,2,"A3:E3"));
        assertThat(result.rows().total()).isEqualTo(3);
        assertThat(result.rows().records().getFirst().cells()).doesNotContainKey("F");
        assertThat(query("XLSX","按月份统计销售额",12,20).rows().records()).isEmpty();
    }

    @Test
    void answersLocalQuestionsWithDateNumericAndRatePlans() throws Exception {
        assertThat(query("XLS","12 月份一共有多少笔订单？",1,20).summary().total().value()).isEqualTo("2");
        var selected = query("XLSX","查询金额超过500元的订单",1,20);
        assertThat(selected.rows().records()).extracting(Detail::cellRange).containsExactly("A3:E3");
        var rate = query("XLS","哪个商品的退款率最高？",1,20);
        assertThat(rate.groups().records()).extracting(Group::value).containsExactly("50","0");
        assertThat(rate.groups().records().getFirst().group()).isEqualTo("手机");
        assertThat(query("XLSX","商品包含手",1,20).matchedRows()).isEqualTo(2);
    }

    @Test
    void comparesReorderedColumnsAndLocatesDeletedRowsInBaseline() throws Exception {
        var request = new Request(null,ID,"本月",null,"比较两张表",null,null,null,null,null,null,
                null,null,"订单号",new Compare(ID,"上月",null,"编号"),true,null,null);
        byte[] source = workbook("XLSX");
        var result = engine(source,"XLSX",request).compare(new ByteArrayInputStream(source),source.length,"XLSX");
        assertThat(result.matchedRows()).isEqualTo(3);
        assertThat(result.summary()).isEqualTo(new Summary(null,1,1,1,1));
        assertThat(result.rows().records()).extracting(d -> d.comparison().status()).containsExactly("变更","新增","移除");
        assertThat(result.rows().records().getFirst().comparison().previous()).containsEntry("D","520");
        assertThat(result.rows().records().getLast().sheetName()).isEqualTo("上月");
        assertThat(result.rows().records().getLast().cellRange()).isEqualTo("A4:E4");
    }

    @Test
    void rejectsUnrecognizedQuestionHiddenSheetAndBadField() {
        assertThatThrownBy(() -> query("XLSX","select * from anything",1,20)).isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(() -> engine(workbook("XLSX"),"XLSX",new Request(null,ID,"隐藏",null,null,null,
                null,null,null,null,null,null,null,null,null,null,null,null))).isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(() -> engine(workbook("XLSX"),"XLSX",new Request(null,ID,null,null,null,List.of("不存在"),
                null,null,null,null,null,null,null,null,null,null,null,null))).isInstanceOf(InvalidDocumentException.class);
    }

    private static Result query(String format,String question,int page,int size) throws Exception {
        return engine(workbook(format),format,new Request(null,ID,null,null,question,null,null,null,
                null,null,null,null,null,null,null,null,page,size)).query();
    }

    private static StructuredTableEngine engine(byte[] file,String format,Request request) throws IOException {
        return new StructuredTableEngine(new ByteArrayInputStream(file),file.length,format,request);
    }

    static byte[] workbook(String format) throws IOException {
        try (Workbook book = "XLS".equals(format) ? new HSSFWorkbook() : new XSSFWorkbook();
             var target = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("本月");
            row(sheet,0,"订单明细");
            row(sheet,1,"订单号","商品","下单时间","金额","退款状态","隐藏列");
            row(sheet,2,"a1","手机","2026-12-01",500.1,"已退款","隐藏值");
            row(sheet,3,"a2","手机","2026-12-03",100.2,"未退款");
            row(sheet,4,"a3","电脑","2026-11-30",30,"未退款");
            row(sheet,5,"a4","电脑","2026-11-30",200,"未退款");
            sheet.getRow(5).setZeroHeight(true);
            sheet.setColumnHidden(5,true);
            var old = book.createSheet("上月");
            row(old,0,"商品","编号","下单时间","退款状态","金额");
            row(old,1,"手机","a1","2026-12-01","已退款",520);
            row(old,2,"手机","a2","2026-12-03","未退款",100.2);
            row(old,3,"平板","a5","2026-11-20","未退款",12);
            book.createSheet("隐藏");
            book.setSheetHidden(2,true);
            book.write(target);
            return target.toByteArray();
        }
    }

    private static void row(Sheet sheet,int index,Object... values) {
        Row row = sheet.createRow(index);
        for (int i=0;i<values.length;i++) {
            Cell cell=row.createCell(i);
            if (values[i] instanceof Number n) cell.setCellValue(n.doubleValue());
            else cell.setCellValue(values[i].toString());
        }
    }
}
