package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.Processing.Rules;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;

/**
 * 验证新增格式、版面和表头定位，以及对敏感信息、错误结构和超限清洗表达式的处理。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class DocumentProcessingTest {
    private static Rules rules(String mode,List<String> fields) {
        return new Rules(mode,true,List.of("^内部资料.*$"),fields,true,"AUTO",2,"编号",true,500,50);
    }

    private static List<TextChunk> split(byte[] data,String format,Rules rules) throws Exception {
        return new KnowledgeDocumentChunker().split(null,new ByteArrayInputStream(data),format,data.length,
                rules.chunkSizeCharacters(),rules.chunkOverlapCharacters(),3000,null,null,new ProcessingSession(rules,false));
    }

    private static String read(String data,String format,List<String> fields) throws Exception {
        return split(data.getBytes(StandardCharsets.UTF_8),format,rules("MASK",fields))
                .stream().map(TextChunk::content).collect(Collectors.joining("\n"));
    }

    @Test
    void parsesStructuredRecordsWithoutExecutingEmbeddedMarkup() throws Exception {
        assertThat(read("名称,手机号,备注\r\n\"甲,乙\",13812345678,\"说明\n换行\"\r\n","CSV",List.of("名称","备注")))
                .contains("名称：甲,乙","备注：说明\n换行").doesNotContain("手机号");
        assertThat(read("[{\"用户\":{\"姓名\":\"小王\",\"编号\":23},\"备注\":false}]","JSON",List.of("姓名")))
                .contains("用户.姓名：小王").doesNotContain("编号","备注");
        assertThat(read("<order id='2'><item>主机</item><secret>忽略</secret></order>","XML",List.of("id","item")))
                .contains("order/@id：2","order/item：主机").doesNotContain("忽略");
        assertThat(read("<title>安装说明</title><header>广告</header><main><h1>第一步</h1><script>外部脚本</script>"
                +"<p>读取<b>文档</b></p></main>","HTML",List.of())).contains("第一步","读取文档").doesNotContain("广告","外部脚本");
        assertThatThrownBy(()->read("<!DOCTYPE demo [<!ENTITY sample '测试'>]><demo>&sample;</demo>","XML",List.of()))
                .isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(()->read("title\n\"broken","CSV",List.of())).isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(()->read("[] []","JSON",List.of())).isInstanceOf(InvalidDocumentException.class);
    }

    @Test
    void sanitizesHeadingsAndBodyBeforeSplitting() throws Exception {
        String value="# 联系人 13812345678\n\n内部资料 标题\n\n姓名   张三，电话 13912345678，"
                +"邮箱 a@example.com，身份证 110101200001010019，银行卡 6217000000000000，appKey=abcdefgh";
        var parts=split(value.getBytes(StandardCharsets.UTF_8),"MARKDOWN",rules("MASK",List.of()));
        assertThat(parts.getFirst().headingPath()).contains("手机已隐藏").doesNotContain("13812345678");
        assertThat(parts.getFirst().content()).contains("姓名 张三","银行卡已隐藏","身份证已隐藏","邮箱已隐藏","密钥已隐藏")
                .doesNotContain("内部资料","13912345678","example","abcdefgh");
        var warn=new ProcessingSession(rules("WARN",List.of()),false);
        assertThat(warn.text(value)).contains("13912345678");
        assertThat(warn.findings()).containsEntry("手机",2);
        assertThatThrownBy(()->new ProcessingSession(rules("BLOCK",List.of()),false).text(value))
                .isInstanceOf(InvalidDocumentException.class).hasMessageContaining("阻止发布").hasMessageNotContaining("13812345678");
        assertThatThrownBy(()->new ProcessingSession(new Rules("WARN",false,List.of("(a+)+"),List.of(),
                false,"NORMAL",0,"",false,50,2),false)).isInstanceOf(InvalidDocumentException.class);
    }

    @Test
    void keepsBothPowerPointPageNumbersAndSpeakerNotes() throws Exception {
        try (var show=new XMLSlideShow();var out=new ByteArrayOutputStream()) {
            var first=show.createSlide();
            first.createTextBox().setText("第一页标题");
            show.getNotesSlide(first).createTextBox().setText("演讲备注");
            show.createSlide().createTextBox().setText("第二页正文");
            show.write(out);
            var parts=split(out.toByteArray(),"PPTX",rules("MASK",List.of()));
            assertThat(parts.getFirst().pageNumber()).isEqualTo(1);
            assertThat(parts.getFirst().content()).contains("第一页标题","演讲备注");
            assertThat(parts.getLast().pageNumber()).isEqualTo(2);
            assertThat(parts.getLast().content()).contains("第二页正文").doesNotContain("第一页");
        }
        try (var show=new HSLFSlideShow();var out=new ByteArrayOutputStream()) {
            show.createSlide().createTextBox().setText("旧版演示文稿");
            show.write(out);
            var parts=split(out.toByteArray(),"PPT",rules("MASK",List.of()));
            assertThat(parts.getFirst().pageNumber()).isEqualTo(1);
            assertThat(parts.getFirst().content()).contains("旧版演示文稿");
        }
    }

    @Test
    void joinsUniqueKeyWithMultiRowSpreadSheetHeaders() throws Exception {
        try (var book=new XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var customers=book.createSheet("用户");
            var head=customers.createRow(0);
            head.createCell(0).setCellValue("用户资料");
            customers.addMergedRegion(new CellRangeAddress(0,0,0,1));
            var second=customers.createRow(1);
            second.createCell(0).setCellValue("编号");
            second.createCell(1).setCellValue("姓名");
            var customer=customers.createRow(2);
            customer.createCell(0).setCellValue("X01");
            customer.createCell(1).setCellValue("李明");
            var sheet=book.createSheet("订单");
            sheet.createRow(0).createCell(0).setCellValue("订单信息");
            sheet.createRow(1).createCell(0).setCellValue("编号");
            sheet.createRow(2).createCell(0).setCellValue("X01");
            book.write(out);
            var last=split(out.toByteArray(),"XLSX",rules("WARN",List.of())).getLast();
            assertThat(last.sheetName()).isEqualTo("订单");
            assertThat(last.content()).contains("关联 用户 第 3 行","用户资料 > 姓名：李明");
        }
    }

    @Test
    void ordersPdfColumnsAndRemovesRepeatedMargins() throws Exception {
        try (var pdf=new PDDocument();var out=new ByteArrayOutputStream()) {
            var page=new PDPage();
            pdf.addPage(page);
            try (var text=new PDPageContentStream(pdf,page)) {
                var font=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                for (int row=1;row<=5;row++) for (int col=0;col<2;col++) {
                    text.beginText();
                    text.setFont(font,12);
                    text.newLineAtOffset(150+col*200,750-row*20);
                    text.showText((col==0?"left":"right")+row);
                    text.endText();
                }
            }
            pdf.save(out);
            var first=split(out.toByteArray(),"PDF",rules("WARN",List.of())).getFirst();
            assertThat(first.content()).containsSubsequence("left1","left5","right1","right5");
            assertThat(first.pageNumber()).isEqualTo(1);
        }
        var pages=List.of(new KnowledgePdfReader.PageText(1,"手册\n安装\n第 1 页"),
                new KnowledgePdfReader.PageText(2,"手册\n配置\n第 2 页"),
                new KnowledgePdfReader.PageText(3,"手册\n启动\n第 3 页"));
        var clean=new ArrayList<String>();
        PdfLayout.publish(pages,true,p->clean.add(p.content()));
        assertThat(clean).containsExactly("安装","配置","启动");
    }
}
