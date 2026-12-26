package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.Processing.Rules;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import org.apache.poi.sl.usermodel.*;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.jsoup.Jsoup;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/**
 * 提取 UTF-8 结构化文件、离线 HTML 与 PowerPoint 演示文稿，保留字段名称和幻灯片页码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class AdditionalDocumentReader {
    private static final int LIMIT=8*1024*1024;
    private static final int MAX_RECORDS=300_000;

    private AdditionalDocumentReader() {}

    record Block(String heading, Integer page, String value) {}

    static void read(Path path,String format, Rules rules, Consumer<Block> consumer) {
        // 限制表头、层级路径等在大量记录上重复展开后的总量。
        int[] remaining={4*LIMIT};
        Consumer<Block> emit=block->{
            if ((remaining[0]-=block.value().length())<0) throw new InvalidDocumentException("展开后的文档正文过长，请拆分文件");
            consumer.accept(block);
        };
        try {
            if (format.equals("PPT") || format.equals("PPTX")) {
                slides(path,format,rules.slideNotes(),emit);
                return;
            }
            if (java.nio.file.Files.size(path)>LIMIT) throw new InvalidDocumentException(format+" 结构化文本最多 8 MiB");
            var text=java.nio.file.Files.readString(path);
            if (text.startsWith("\ufeff")) text=text.substring(1);
            if (text.indexOf(0)>=0) throw new InvalidDocumentException("文档不能包含空字符");
            var fields=new HashSet<>(rules.fields());
            switch (format) {
                case "HTML" -> html(text,emit);
                case "CSV" -> csv(text,fields,emit);
                case "JSON" -> json(text,fields,emit);
                case "XML" -> xml(text,fields,emit);
                default -> throw new InvalidDocumentException("不支持此文档格式");
            }
        } catch (InvalidDocumentException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidDocumentException(format+" 内容无效、受密码保护或与扩展名不符");
        }
    }

    private static void slides(Path file, String type, boolean notes, Consumer<Block> emit) throws IOException {
        if (type.equals("PPTX")) KnowledgeOfficeArchive.validate(file,type);
        try (var show=SlideShowFactory.create(file.toFile(),null,true)) {
            if ((show instanceof HSLFSlideShow)!=type.equals("PPT")) throw new InvalidDocumentException("演示文稿与文件类型不符");
            if (show.getSlides().size()>1000) throw new InvalidDocumentException("演示文稿最多 1000 页");
            int page=0, total=0;
            for (var slide:show.getSlides()) {
                page++;
                String heading=Objects.toString(slide.getTitle(),"").strip();
                StringBuilder text=new StringBuilder();
                shapes(slide,text,0);
                if (notes && slide.getNotes()!=null) {
                    var body=new StringBuilder();
                    shapes(slide.getNotes(),body,0);
                    if (!body.isEmpty()) text.append("\n备注\n").append(body);
                }
                total+=text.length();
                if (total>LIMIT) throw new InvalidDocumentException("演示文稿文本过长，请分卷上传");
                if (!text.isEmpty()) emit.accept(new Block(heading.isBlank()?"幻灯片 "+page:heading,page,text.toString().strip()));
            }
        }
    }

    private static void shapes(ShapeContainer<?,?> container, StringBuilder text, int depth) {
        if (depth>24) throw new InvalidDocumentException("幻灯片分组层数过多");
        for (var shape:container.getShapes()) {
            if (shape instanceof TextShape<?,?> part) {
                if (!part.getText().isBlank()) text.append(part.getText().replace("\0","").strip()).append('\n');
            } else if (shape instanceof TableShape<?,?> table) {
                if ((long)table.getNumberOfRows()*table.getNumberOfColumns()>MAX_RECORDS) throw new InvalidDocumentException("幻灯片表格过大");
                for (int row=0;row<table.getNumberOfRows();row++) {
                    var cells=new StringJoiner(" | ");
                    for (int col=0;col<table.getNumberOfColumns();col++) {
                        var cell=table.getCell(row,col);
                        if (cell!=null) cells.add(cell.getText().replace("\0","").strip());
                    }
                    text.append(cells).append('\n');
                }
            } else if (shape instanceof ShapeContainer<?,?> nested) shapes(nested,text,depth+1);
            if (text.length()>LIMIT) throw new InvalidDocumentException("幻灯片文本过长");
        }
    }

    private static void html(String text,Consumer<Block> emit) {
        var document=Jsoup.parse(text);
        document.select("script,style,link,template,noscript,svg,nav,footer,iframe,form,aside,[hidden],[aria-hidden=true]").remove();
        var content=document.selectFirst("main,article,[role=main]");
        if (content==null) content=document.body();
        String title=document.title().strip();
        if (!title.isBlank()) emit.accept(new Block(title,null,title));
        var root=content;
        StringBuilder body=new StringBuilder();
        // 深度优先仅提取文本节点，保留嵌套块的分段，外链和资源不会被访问。
        root.traverse(new org.jsoup.select.NodeVisitor() {
            /** 在块首插入分隔，内联内容保持原顺序。 */
            @Override public void head(org.jsoup.nodes.Node node,int depth) {
                if (node instanceof org.jsoup.nodes.Element el && (el.isBlock() || el.normalName().equals("br"))) body.append('\n');
                if (node instanceof org.jsoup.nodes.TextNode part) body.append(part.getWholeText());
            }
            /** 块尾换行，表格区分列。 */
            @Override public void tail(org.jsoup.nodes.Node node,int depth) {
                if (node instanceof org.jsoup.nodes.Element el) {
                    if (el.normalName().equals("td") || el.normalName().equals("th")) body.append(" | ");
                    else if (el.isBlock()) body.append('\n');
                }
            }
        });
        for (String line:body.toString().split("\\R+")) if (!line.isBlank()) emit.accept(new Block(title,null,line.strip()));
    }

    private static void csv(String data,Set<String> fields,Consumer<Block> emit) {
        List<String> headers=null;
        var row=new ArrayList<String>();
        var value=new StringBuilder();
        boolean quoted=false, closed=false;
        int count=0;
        for (int i=0;i<=data.length();i++) {
            char c=i<data.length()?data.charAt(i):'\n';
            if (quoted) {
                if (c!='"') value.append(c);
                else if (i+1<data.length() && data.charAt(i+1)=='"') {
                    value.append('"');
                    i++;
                } else {
                    quoted=false;
                    closed=true;
                }
            } else if (c==',' || c=='\n' || c=='\r') {
                if (++count>MAX_RECORDS || row.size()>4095) throw new InvalidDocumentException("CSV 行列数超过上限");
                row.add(value.toString().strip());
                value.setLength(0);
                closed=false;
                if (c==',') continue;
                if (c=='\r' && i+1<data.length() && data.charAt(i+1)=='\n') i++;
                if (headers==null && row.stream().anyMatch(s->!s.isBlank())) {
                    headers=List.copyOf(row);
                } else if (headers!=null) {
                    var parts=new StringJoiner(" | ");
                    for (int col=0;col<row.size();col++) {
                        String label=col>=headers.size() || headers.get(col).isBlank()?"列"+(col+1):headers.get(col);
                        if (!row.get(col).isBlank() && (fields.isEmpty() || fields.contains(label))) parts.add(label+"："+row.get(col));
                    }
                    if (parts.length()>0) emit.accept(new Block(null,null,parts.toString()));
                }
                row.clear();
            } else if (!closed && c=='"' && value.isEmpty()) quoted=true;
            else if (closed || c=='"') throw new InvalidDocumentException("CSV 引号或分隔符不正确");
            else value.append(c);
        }
        if (quoted) throw new InvalidDocumentException("CSV 引号未闭合");
    }

    private static void json(String data,Set<String> fields,Consumer<Block> emit) {
        try (var parser=new JsonFactory().createParser(data)) {
            var path=new ArrayDeque<String>();
            String name="";
            int count=0, roots=0;
            for (var token=parser.nextToken();token!=null;token=parser.nextToken()) {
                if (++count>MAX_RECORDS || path.size()>64) throw new InvalidDocumentException("JSON 结构过大或层级过深");
                if (token==JsonToken.PROPERTY_NAME) {
                    name=parser.currentName();
                    if (name.length()>160 || name.indexOf(0)>=0) throw new InvalidDocumentException("JSON 键名过长或包含空字符");
                } else if (token.isStructEnd()) path.removeLast();
                else {
                    if (path.isEmpty() && ++roots>1) throw new InvalidDocumentException("JSON 仅支持单个根节点");
                    if (token.isStructStart()) path.addLast(name);
                    else if (token!=JsonToken.VALUE_NULL && (fields.isEmpty() || fields.contains(name) || path.stream().anyMatch(fields::contains))) {
                        String value=parser.getString();
                        if (value.indexOf(0)>=0) throw new InvalidDocumentException("JSON 字段不能包含空字符");
                        String full=String.join(".",path)+(name.isEmpty()?"":"."+name);
                        String title=full.replaceAll("^\\.+|\\.+$","").replaceAll("\\.{2,}",".");
                        if (!value.isBlank()) emit.accept(new Block(null,null,(title.isBlank()?"":title+"：")+value));
                    }
                    name="";
                }
            }
        }
    }

    private static void xml(String data,Set<String> fields,Consumer<Block> emit) throws Exception {
        var factory=XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD,false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
        factory.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");
        var parser=factory.createXMLStreamReader(new StringReader(data));
        var path=new ArrayDeque<String>();
        int count=0;
        try {
            while (parser.hasNext()) {
                int event=parser.next();
                if (++count>MAX_RECORDS || path.size()>64) throw new InvalidDocumentException("XML 结构过大或层级过深");
                switch (event) {
                    case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE ->
                            throw new InvalidDocumentException("禁止 XML 文档声明和实体引用");
                    case XMLStreamConstants.START_ELEMENT -> {
                        if (parser.getLocalName().length()>160) throw new InvalidDocumentException("XML 元素名称过长");
                        path.addLast(parser.getLocalName());
                        for (int i=0;i<parser.getAttributeCount();i++) {
                            String name=parser.getAttributeLocalName(i);
                            if (fields.isEmpty() || fields.contains(name)) emit.accept(
                                    new Block(null,null,String.join("/",path)+"/@"+name+"："+parser.getAttributeValue(i)));
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> path.removeLast();
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                        if (!parser.isWhiteSpace() && (fields.isEmpty() || fields.contains(path.peekLast()))) {
                            emit.accept(new Block(null,null,String.join("/",path)+"："+parser.getText().strip()));
                        }
                    }
                    default -> { }
                }
            }
        } finally {
            parser.close();
        }
    }
}
