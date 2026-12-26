package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgePdfReader.PageText;
import org.apache.pdfbox.text.TextPosition;

import java.util.*;
import java.util.function.Consumer;

/**
 * 按文本坐标恢复左右分栏，识别重复边栏与跨页表格的候选表头，始终保持原页码。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class PdfLayout {
    private final String mode;
    private final List<Glyph> glyphs=new ArrayList<>();
    private boolean overflow;

    PdfLayout(String mode) { this.mode=mode; }

    void add(List<TextPosition> positions) {
        if ("NORMAL".equals(mode) || overflow) return;
        if (glyphs.size()+positions.size()>100_000) { overflow=true; return; }
        for (var p:positions) {
            if (p.getUnicode()!=null && !p.getUnicode().isBlank()) {
                glyphs.add(new Glyph(p.getXDirAdj(),p.getYDirAdj(),p.getWidthDirAdj(),p.getUnicode()));
            }
        }
    }

    private record Glyph(float x,float y,float width,String text) {}

    String finish(String fallback,float width) {
        try {
            if (overflow || glyphs.isEmpty() || width<=0) return fallback;
            var lines=new TreeMap<Integer,List<Glyph>>();
            for (var g:glyphs) lines.computeIfAbsent(Math.round(g.y/3),k->new ArrayList<>()).add(g);
            float mid=width/2;
            int split=0, wide=0;
            var left=new StringBuilder();
            var right=new StringBuilder();
            for (var line:lines.values()) {
                line.sort(Comparator.comparingDouble(Glyph::x));
                var a=new StringBuilder();
                var b=new StringBuilder();
                float end=0, start=width;
                for (var g:line) {
                    if (g.x<mid) {
                        if (!a.isEmpty() && g.x-end>1.8) a.append(' ');
                        a.append(g.text);
                    } else {
                        start=Math.min(start,g.x);
                        if (!b.isEmpty() && g.x-end>1.8) b.append(' ');
                        b.append(g.text);
                    }
                    end=g.x+g.width;
                }
                float boundary=0;
                for (var g:line) if (g.x<mid) boundary=Math.max(boundary,g.x+g.width);
                if (!a.isEmpty() && !b.isEmpty()) {
                    if (start-boundary>width*0.035 && boundary>mid*0.45 && start<mid*1.55) split++;
                    else if (start-boundary<width*0.015) wide++;
                }
                if (!a.isEmpty()) left.append(a).append('\n');
                if (!b.isEmpty()) right.append(b).append('\n');
            }
            if (left.isEmpty() || right.isEmpty() || ("AUTO".equals(mode) && (split<4 || split*2<lines.size() || wide>1))) return fallback;
            return left.append('\n').append(right).toString().replace("\0","").strip();
        } finally {
            glyphs.clear();
            overflow=false;
        }
    }

    static void publish(List<PageText> pages, boolean margins, Consumer<PageText> emit) {
        var heads=new HashMap<String,Integer>();
        var feet=new HashMap<String,Integer>();
        if (margins && pages.size()>=3) for (var page:pages) {
            String[] lines=page.content().split("\\R+");
            if (lines.length>=3) {
                heads.merge(edge(lines[0]),1,Integer::sum);
                feet.merge(edge(lines[lines.length-1]),1,Integer::sum);
            }
        }
        int threshold=Math.max(3,(pages.size()*2+2)/3);
        String previousHeader=null;
        int previousPage=0;
        for (var page:pages) {
            String[] lines=page.content().split("\\R+");
            int from=0,to=lines.length;
            if (to>=3 && heads.getOrDefault(edge(lines[0]),0)>=threshold && lines[0].length()<100) from++;
            if (to>=3 && feet.getOrDefault(edge(lines[to-1]),0)>=threshold && lines[to-1].length()<100) to--;
            String body=page.content();
            if (from>0 || to<lines.length) body=String.join("\n",Arrays.copyOfRange(lines,from,to));
            // 仅明确分隔且列数一致的连续表格复用表头，原件定位始终指向数据页。
            if (previousHeader!=null && previousPage+1==page.number() && columns(lines[from])==columns(previousHeader)
                    && lines[from].matches(".*\\d.*")) body="续表 · "+previousHeader+'\n'+body;
            else previousHeader=columns(lines[from])>=3 && !lines[from].matches(".*\\d.*")
                    && lines[from].length()<300 ? lines[from] : null;
            if (previousHeader!=null && columns(previousHeader)!=columns(lines[to-1])) previousHeader=null;
            previousPage=page.number();
            emit.accept(new PageText(page.number(),body));
        }
    }

    private static int columns(String line) { return line.strip().split("\\s*\\|\\s*|\\t+| {2,}").length; }
    private static String edge(String line) { return line.strip().replaceAll("\\d+","#"); }
}
