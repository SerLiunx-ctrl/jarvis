package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.Processing.Rules;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 为单次解析编译清洗规则，在分片前统一检测正文、标题和工作表名。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class ProcessingSession {
    // 先处理有上下文的密钥，再处理长编号。匹配结果不包含原值。
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?<key>(?i:(?:api[_-]?key|access[_-]?token|app[_-]?key|secret|password|密码|密钥)\\s{0,8}[\"']?\\s{0,8}[:=：]\\s{0,8}[\"']?[^\\s\"',;]{4,256}|(?:sk-|AKIA)[a-z0-9_\\-]{14,240}))"
            + "|(?<email>[a-zA-Z0-9_.%+-]{1,64}@[a-zA-Z0-9.-]{1,180}\\.[a-zA-Z]{2,20})"
            + "|(?<![0-9])(?:(?<id>[1-9]\\d{5}(?:19|20)\\d{9}[0-9Xx])"
            + "|(?<phone>(?:\\+?86[ -]?)?1[3-9]\\d[ -]?\\d{4}[ -]?\\d{4})"
            + "|(?<card>(?:\\d[ -]?){15,18}\\d))(?![0-9])");
    private static final Pattern SPACES = Pattern.compile("[\\p{Zs}\\t]+");
    private static final String[] GROUPS={"key","email","id","phone","card"};
    private static final String[] LABELS={"密钥","邮箱","身份证","手机","银行卡"};
    private final List<Pattern> filters;
    private final Map<String,Integer> findings=new LinkedHashMap<>();
    private final StringBuilder extracted;
    private final boolean preview;
    final Rules rules;

    ProcessingSession(Rules rules, boolean preview) {
        this.rules=rules;
        this.preview=preview;
        this.extracted=preview?new StringBuilder():null;
        this.filters=rules.removePatterns().stream().map(ProcessingSession::compile).toList();
    }

    static Rules validate(Rules rules) {
        if (rules==null || rules.sensitiveMode()==null || !Set.of("MASK","WARN","BLOCK","REVIEW").contains(rules.sensitiveMode())
                || rules.pdfColumns()==null || !Set.of("NORMAL","AUTO","TWO").contains(rules.pdfColumns())
                || rules.headerRows()<0 || rules.headerRows()>8 || rules.chunkSizeCharacters()<1
                || rules.chunkSizeCharacters()>100_000 || rules.chunkOverlapCharacters()<0
                || rules.chunkOverlapCharacters()>=rules.chunkSizeCharacters()) {
            throw new InvalidDocumentException("请检查敏感项处理、版面、表头行数和切片参数");
        }
        if (rules.joinColumn()==null || rules.joinColumn().length()>120 || rules.joinColumn().indexOf(0)>=0
                || rules.fields()==null || rules.fields().size()>64 || rules.fields().stream().anyMatch(s -> s==null
                || s.isBlank() || s.length()>128 || s.indexOf(0)>=0)) throw new InvalidDocumentException("字段选择或关联列名无效");
        if (rules.removePatterns()==null || rules.removePatterns().size()>8) throw new InvalidDocumentException("最多支持 8 条清洗规则");
        rules.removePatterns().forEach(ProcessingSession::compile);
        return rules;
    }

    private static Pattern compile(String expression) {
        if (expression==null || expression.isBlank() || expression.length()>120 || expression.indexOf(0)>=0
                || expression.matches(".*[()|].*") || expression.contains("\n") || expression.contains("\r")
                || Pattern.compile("\\{(?!\\d{1,2}(?:,\\d{1,2})?})|\\\\[QEXG0-9]").matcher(expression).find()) {
            throw new InvalidDocumentException("清洗表达式限 120 字符，不支持分组、分支、反向引用或三位以上重复次数");
        }
        try {
            var regex=Pattern.compile(expression,Pattern.MULTILINE);
            if (!regex.matcher("").find()) return regex;
        } catch (PatternSyntaxException ignored) {
            // 不在错误信息中回显用户规则。
        }
        throw new InvalidDocumentException("清洗正则无效或可匹配空字符串");
    }

    String text(String content) {
        if (preview && content!=null && !content.isBlank()) {
            if (content.length()+extracted.length()>1_000_000) throw new InvalidDocumentException("可校正的正文最多 100 万字符");
            if (!extracted.isEmpty()) extracted.append("\n\n");
            extracted.append(content);
        }
        return field(content);
    }

    String field(String content) {
        if (content==null || content.isEmpty()) return content;
        for (var filter:filters) {
            try {
                content=filter.matcher(new BoundedInput(content)).replaceAll("");
            } catch (StackOverflowError error) {
                throw new InvalidDocumentException("清洗规则过于复杂，请简化表达式");
            }
        }
        if (rules.normalizeSpace()) content=SPACES.matcher(content).replaceAll(" ");
        var matcher=SENSITIVE.matcher(content);
        boolean mask=rules.sensitiveMode().equals("MASK");
        var result=mask?new StringBuilder():null;
        while (matcher.find()) {
            int i=0;
            while (matcher.start(GROUPS[i])<0) i++;
            findings.merge(LABELS[i],1,Integer::sum);
            if (!preview && rules.sensitiveMode().equals("BLOCK")) {
                throw new InvalidDocumentException("包含疑似"+LABELS[i]+"，已按知识库规则阻止发布");
            }
            if (mask) matcher.appendReplacement(result,"【"+LABELS[i]+"已隐藏】");
        }
        return mask?matcher.appendTail(result).toString():content;
    }

    Map<String,Integer> findings() { return Map.copyOf(findings); }
    String extracted() { return extracted.toString(); }

    // 对回溯和重复试探统一设置字符访问预算，超过即拒绝该文档，绝不跳过清洗。
    private static final class BoundedInput implements CharSequence {
        private final String value;
        private int budget;
        BoundedInput(String value) {
            this.value=value;
            budget=(int)Math.min(100_000_000L,10_000L+value.length()*80L);
        }
        /** 返回原文本长度。 */
        @Override public int length() { return value.length(); }
        /** 扣减读取预算后返回单个字符。 */
        @Override public char charAt(int i) {
            if (--budget<0) throw new InvalidDocumentException("清洗规则计算超限，请缩小匹配范围");
            return value.charAt(i);
        }
        /** 供正则替换读取保留部分。 */
        @Override public CharSequence subSequence(int start,int end) { return value.subSequence(start,end); }
        /** 未命中规则时原样保留内容。 */
        @Override public String toString() { return value; }
    }
}
