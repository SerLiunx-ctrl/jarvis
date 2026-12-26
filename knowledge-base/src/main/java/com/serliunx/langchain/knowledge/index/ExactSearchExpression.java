package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 将显式布尔检索语句解析为受限谓词，词项一律单独绑定，避免用户文本进入 SQL。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class ExactSearchExpression {
    private enum Token { TERM, AND, OR, NOT, OPEN, CLOSE, END }
    private final String text;
    private final List<String> values=new ArrayList<>();
    private int cursor;
    private Token token;
    private String word;
    private String predicate;

    private ExactSearchExpression(String text) {
        this.text=text;
        next();
        predicate=or(0);
        if (token!=Token.END) throw invalid("括号不匹配");
    }

    /** 解析 expr: 指令，未显式开启时保持普通问题的原有语义。 */
    public static ExactSearchExpression parse(String question) {
        return question.regionMatches(true,0,"expr:",0,5)?new ExactSearchExpression(question.substring(5)):null;
    }

    /** 仅返回由程序构造的谓词与占位符，不含原始词项。 */
    public String predicate() { return predicate; }

    /** 返回 MyBatis 按下标绑定的词项列表。 */
    public List<String> getValues() { return List.copyOf(values); }

    /** 用于向量召回和候选重排的文本，过滤表达式仍独立强制执行。 */
    public String query() { return String.join(" ",values); }

    private String or(int depth) {
        StringBuilder result=new StringBuilder(and(depth));
        while(token==Token.OR) {
            next();
            result.append(" OR ").append(and(depth));
        }
        return "("+result+")";
    }

    private String and(int depth) {
        StringBuilder result=new StringBuilder(factor(depth));
        while(token==Token.AND || token==Token.NOT || token==Token.OPEN || token==Token.TERM) {
            if(token==Token.AND) next();
            result.append(" AND ").append(factor(depth));
        }
        return "("+result+")";
    }

    private String factor(int depth) {
        if(depth>12) throw invalid("嵌套不能超过 12 层");
        if(token==Token.NOT) {
            next();
            return "NOT ("+factor(depth+1)+")";
        }
        if(token==Token.OPEN) {
            next();
            var nested=or(depth+1);
            if(token!=Token.CLOSE) throw invalid("请补全右括号");
            next();
            return nested;
        }
        if(token!=Token.TERM) throw invalid("运算符或括号旁缺少词项");
        if(values.size()>=32) throw invalid("最多包含 32 个词项");
        String value="lower(normalize(CAST(#{expression.values["+values.size()+"]} AS text),NFKC))";
        values.add(word);
        next();
        return "(strpos(lower(normalize(chunk.content,NFKC)),"+value+")>0 OR "
                +"strpos(lower(normalize(coalesce(chunk.heading_path,''),NFKC)),"+value+")>0)";
    }

    private void next() {
        while(cursor<text.length() && Character.isWhitespace(text.charAt(cursor))) cursor++;
        if(cursor==text.length()) { token=Token.END; return; }
        char c=text.charAt(cursor++);
        if(c=='(') { token=Token.OPEN; return; }
        if(c==')') { token=Token.CLOSE; return; }
        if(c=='-') { token=Token.NOT; return; }
        if(c=='"') {
            StringBuilder result=new StringBuilder();
            while(cursor<text.length()) {
                char current=text.charAt(cursor++);
                if(current=='"') {
                    if(result.toString().isBlank()) throw invalid("短语不能为空");
                    word=result.toString();
                    token=Token.TERM;
                    return;
                }
                if(current=='\\' && cursor<text.length() && "\"\\".indexOf(text.charAt(cursor))>=0) {
                    current=text.charAt(cursor++);
                }
                result.append(current);
            }
            throw invalid("请补全引号");
        }
        int start=cursor-1;
        while(cursor<text.length() && !Character.isWhitespace(text.charAt(cursor))
                && "()\"".indexOf(text.charAt(cursor))<0) cursor++;
        word=text.substring(start,cursor);
        token=switch(word.toUpperCase(Locale.ROOT)) {
            case "AND" -> Token.AND;
            case "OR" -> Token.OR;
            case "NOT" -> Token.NOT;
            default -> Token.TERM;
        };
    }

    private static ApiException invalid(String reason) {
        return new ApiException(HttpStatus.BAD_REQUEST,CommonApiCode.INVALID_REQUEST,"精确检索表达式无效，"+reason);
    }
}
