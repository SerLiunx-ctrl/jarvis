package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.*;
import com.serliunx.langchain.knowledge.mapper.KnowledgeInsightMapper.Passage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证图谱路径方向及原文证据、冲突提示、正文去重和部分索引的保护。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class InsightAnalysisTest {
    @Test
    void retainsEvidenceAndOriginalDirectionAlongMultipleHops() {
        var a = passage("订单服务依赖支付服务。");
        var b = passage("支付服务使用Redis。");
        var c = passage("集群管理 Redis。");
        var graph = new EvidenceGraph(List.of(a,b,c));
        var result = graph.traverse("订单服务",3,new PageQuery(1,10));
        assertThat(result.paths().total()).isEqualTo(3);
        var chain = result.paths().records().getLast();
        assertThat(chain.entities()).containsExactly("订单服务","支付服务","Redis","集群");
        assertThat(chain.relations()).extracting(r -> r.evidence().chunkId())
                .containsExactly(a.chunkId(),b.chunkId(),c.chunkId());
        assertThat(chain.relations().getLast().source()).isEqualTo("集群");
        assertThat(graph.traverse("无关",3,new PageQuery(1,10)).paths().records()).isEmpty();
        assertThat(graph.traverse("订单服务",1,new PageQuery(2,10)).paths().records()).isEmpty();
    }

    @Test
    void surfacesNumericAndBooleanDisagreementFromDifferentDocuments() {
        var a = passage("退款期限为7天。客户端支持导入。");
        var b = passage("退款期限为30天。客户端不支持导入。");
        var graph = new EvidenceGraph(List.of(a,b));
        assertThat(graph.conflicts()).hasSize(2).allSatisfy(issue -> {
            assertThat(issue.first().documentId()).isEqualTo(a.documentId());
            assertThat(issue.second().documentId()).isEqualTo(b.documentId());
            assertThat(issue.kind()).isEqualTo("潜在冲突");
        });
    }

    @Test
    void identifiesNearMatchesButSkipsPartialDocuments() {
        String body = "知识库文档的来源可通过引用切片和页码追溯，正式发布之前需要审核授权范围，归档时应同时清理相关资料。";
        var a=passage(body);
        var b=passage(body.replace("来源","来 源"));
        var c=passage(body.replace("归档","存档"));
        var sample=new Passage(UUID.randomUUID(),"长文档",UUID.randomUUID(),UUID.randomUUID(),0,null,null,null,body,false,5);
        var quality=new InsightQuality();
        assertThat(quality.duplicates(List.of(a,b,c,sample))).extracting(Issue::kind)
                .containsExactly("正文重复","近似正文","近似正文");
        assertThat(quality.limited()).isTrue();
    }

    private static Passage passage(String text) {
        return new Passage(UUID.randomUUID(),"资料.txt",UUID.randomUUID(),UUID.randomUUID(),0,null,null,null,text,false,1);
    }
}
