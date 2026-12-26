package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证语义边界、跨页隔离、技术词扩展以及增量索引的顺序和去重。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class ModelIntelligenceTest {
    @Test
    void semanticGroupsRespectTopicPageAndCodePointOverlap() {
        String segment = "一段包含多个有关数据库恢复设置的技术说明。";
        String next = "另外介绍一组主题不同的金融账务计算公式。";
        var result = IndexIntelligence.semantic(List.of(
                        new TextChunk(segment+next,"说明",1,null,null),
                        new TextChunk("下一页的图像描述","说明",2,null,null)),
                100,4,0.5,10,1,batch -> batch.stream()
                        .map(text->text.equals(segment)?new float[]{1,0}:new float[]{0,1}).toList());
        assertThat(result).extracting(TextChunk::content).containsExactly(segment,
                segment.substring(segment.length()-4)+next,"下一页的图像描述");
        assertThat(result).extracting(TextChunk::pageNumber).containsExactly(1,1,2);
        var unicode = IndexIntelligence.semantic(List.of(new TextChunk("甲乙😀丙丁戊",null,null,null,null)),
                3,1,0.3,10,2,batch->List.of(new float[]{1,0}));
        assertThat(unicode).extracting(TextChunk::content).containsExactly("甲乙😀","😀丙丁","丁戊");
    }

    @Test
    void unchangedAndRepeatedInputsReusePublishedVectors() {
        var requests = new ArrayList<String>();
        var existing = new HashMap<String,float[]>();
        existing.put("已发布",new float[]{1,0});
        var batch = new IndexIntelligence.Incremental(existing, texts -> {
            requests.addAll(texts);
            return texts.stream().map(s->new float[]{0,1}).toList();
        });
        var first = batch.vectors(List.of("已发布","修改","修改","已发布"));
        assertThat(first.getFirst()).containsExactly(1f,0f);
        assertThat(first.get(1)).containsExactly(0f,1f);
        assertThat(batch.vectors(List.of("修改")).getFirst()).isSameAs(first.get(1));
        assertThat(requests).containsExactly("修改");
    }

    @Test
    void localExpansionDecomposesAndPreservesDriverNames() {
        assertThat(KnowledgeHybridRetriever.localQueries("PVE 安装 vfio-pci；i915 如何配置"))
                .containsExactly("PVE 安装 vfio-pci","i915 如何配置","Proxmox VE 安装 vfio-pci；i915 如何配置");
    }
}
