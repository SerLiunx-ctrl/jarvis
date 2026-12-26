package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import com.serliunx.langchain.knowledge.dto.RetrievalTuning.Kind;
import com.serliunx.langchain.knowledge.entity.KnowledgeSearchRuleEntity;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析每个知识库内对当前问题生效的词典与定向排序，禁止跨库扩散。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
record SearchIntervention(List<String> expansions,List<UUID> hidden,Map<UUID,Kind> actions) {
    static final SearchIntervention NONE=new SearchIntervention(List.of(),List.of(),Map.of());

    static SearchIntervention resolve(List<KnowledgeSearchRuleEntity> rules,String text,boolean exact) {
        if (rules==null || rules.isEmpty()) return NONE;
        String question=Normalizer.normalize(text,Normalizer.Form.NFKC);
        var expansions=new LinkedHashSet<String>();
        Map<UUID,Kind> actions=new LinkedHashMap<>();
        for (var rule:rules) {
            if(rule.getKind()==Kind.SYNONYM) {
                if(!exact && expansions.size()<8) synonyms(rule,question,expansions);
            } else if (rule.getPhrase().equalsIgnoreCase(question)) {
                // 规则按最近修改顺序读取。重复配置时屏蔽优先，其他操作取最新一条。
                actions.merge(rule.getDocumentId(),rule.getKind(),(a,b)-> b==Kind.HIDE?b:a);
            }
        }
        return new SearchIntervention(List.copyOf(expansions),
                actions.entrySet().stream().filter(e->e.getValue()==Kind.HIDE).map(Map.Entry::getKey).toList(),
                Map.copyOf(actions));
    }

    private static void synonyms(KnowledgeSearchRuleEntity rule,String question,Set<String> expansions) {
        var forms=new ArrayList<>(List.of(rule.getAliases().split("\\n")));
        forms.addFirst(rule.getPhrase());
        forms.sort(Comparator.comparingInt(String::length).reversed());
        for(String term:forms) {
            if (!question.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT))) continue;
            String left=term.matches("[A-Za-z0-9_].*")?"(?<![a-zA-Z0-9_])":"";
            String right=term.matches(".*[A-Za-z0-9_]")?"(?![a-zA-Z0-9_])":"";
            var match=Pattern.compile(left+Pattern.quote(term)+right,Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE)
                    .matcher(question);
            if (!match.find()) continue;
            for (String alias:forms) {
                if (term.equalsIgnoreCase(alias)) continue;
                String value=match.replaceAll(Matcher.quoteReplacement(alias));
                if (value.codePointCount(0,value.length())<=1200 && !value.equalsIgnoreCase(question)) expansions.add(value);
                if(expansions.size()>=8) return;
            }
            break;
        }
    }

    List<UUID> pins(KnowledgeSearchFilters filters) {
        var allowed=filters.documentIds();
        return actions.entrySet().stream().filter(e->e.getValue()==Kind.PIN)
                .map(Map.Entry::getKey).filter(id->allowed.isEmpty() || allowed.contains(id)).sorted().limit(8).toList();
    }

    static List<KnowledgeSearchMatch> apply(List<KnowledgeSearchMatch> ranked,Map<UUID,SearchIntervention> rules) {
        List<KnowledgeSearchMatch> adjusted=new ArrayList<>(ranked.size());
        Set<UUID> pinned=new HashSet<>();
        for (var hit:ranked) {
            var action=rules.getOrDefault(hit.knowledgeBaseId(),NONE).actions.get(hit.documentId());
            if (action==Kind.HIDE) continue;
            if (action==Kind.DEMOTE || (action==Kind.PIN && pinned.add(hit.documentId()))) {
                double score=action==Kind.PIN ? 1 : hit.score()*.25;
                adjusted.add(hit.ranked(score,hit.ranks(),hit.context()).explain(
                        hit.scoreDetails().adjusted(score-hit.score(),action.name())));
            } else {
                adjusted.add(hit);
            }
        }
        adjusted.sort(Comparator.comparingDouble(KnowledgeSearchMatch::score).reversed()
                .thenComparing(hit->!"PIN".equals(hit.scoreDetails().action())));
        return adjusted;
    }
}
