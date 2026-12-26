package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Result;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.RetrievalTuning.Kind;
import com.serliunx.langchain.knowledge.entity.KnowledgeSearchRuleEntity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

/**
 * 验证精确检索绑定、跨语言术语、限制规则冲突优先级和回归容差。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class SearchInterventionTest {

    @Test
    void bindsLiteralInputAndLimitsExpressionComplexity() {
        assertThat(ExactSearchExpression.parse("AND 和 OR 有何区别")).isNull();
        var parsed=ExactSearchExpression.parse("expr:\"词项 %_?#\" AND (i915 OR vfio-pci) -测试");
        assertThat(parsed.getValues()).containsExactly("词项 %_?#","i915","vfio-pci","测试");
        assertThat(parsed.predicate()).contains("#{expression.values[0]}"," AND "," OR ","NOT (")
                .doesNotContain("i915","词项","vfio-pci","测试");
        for(String invalid:List.of("","()","\"未闭合","A OR","A AND NOT","A )","one ".repeat(33),"NOT ".repeat(13)+"A")) {
            assertThatThrownBy(()->ExactSearchExpression.parse("expr:"+invalid)).isInstanceOf(ApiException.class);
        }
    }

    @Test
    void aliasesAreBidirectionalAndNeverOverrideExplicitExpressions() {
        var alias=new KnowledgeSearchRuleEntity();
        alias.setKind(Kind.SYNONYM);
        alias.setPhrase("PVE");
        alias.setAliases("Proxmox VE\n虚拟化平台");
        var rules=List.of(alias);
        assertThat(SearchIntervention.resolve(rules,"ＰｖＥ安装",false).expansions())
                .containsExactlyInAnyOrder("Proxmox VE安装","虚拟化平台安装");
        assertThat(SearchIntervention.resolve(rules,"虚拟化平台安装",false).expansions()).contains("PVE安装");
        assertThat(SearchIntervention.resolve(rules,"pve2",false).expansions()).isEmpty();
        assertThat(SearchIntervention.resolve(rules,"PVE",true).expansions()).isEmpty();
    }

    @Test
    void hideBeatsPinAndPinCannotReopenExcludedDocuments() {
        var pin=new KnowledgeSearchRuleEntity();
        var hide=new KnowledgeSearchRuleEntity();
        UUID doc=UUID.randomUUID();
        for(var item:List.of(pin,hide)) {
            item.setDocumentId(doc);
            item.setPhrase("PVE");
        }
        pin.setKind(Kind.PIN);
        hide.setKind(Kind.HIDE);
        var both=SearchIntervention.resolve(List.of(pin,hide),"PVE",false);
        assertThat(both.hidden()).containsExactly(doc);
        assertThat(both.pins(KnowledgeSearchFilters.EMPTY)).isEmpty();
        var onlyPin=SearchIntervention.resolve(List.of(pin),"pve",false);
        assertThat(onlyPin.pins(KnowledgeSearchFilters.EMPTY)).containsExactly(doc);
        assertThat(onlyPin.pins(new KnowledgeSearchFilters(List.of(UUID.randomUUID()),List.of(),List.of(),null,null))).isEmpty();
    }

    @Test
    void qualityThresholdIsAnAbsoluteDifferenceWithInclusiveBoundary() {
        var baseline=new Result(null,List.of(),.9,.9,.9,10,10,List.of());
        var latest=new Result(null,List.of(),.9,.8,.9,10,10,List.of());
        assertThat(RetrievalRegressionWorker.regressed(baseline,latest,.1)).isFalse();
        assertThat(RetrievalRegressionWorker.regressed(baseline,latest,.09)).isTrue();
    }
}
