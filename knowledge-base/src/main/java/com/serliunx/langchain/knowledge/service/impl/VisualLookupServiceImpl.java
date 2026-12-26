package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchFilters;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.Source;
import com.serliunx.langchain.knowledge.service.IndexWorkspaceService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchService;
import com.serliunx.langchain.knowledge.service.VisualLookupService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import com.serliunx.langchain.knowledge.dto.VisualLookupResult;
import com.serliunx.langchain.knowledge.index.VisualLookupFeatures;
import com.serliunx.langchain.knowledge.index.VisualLookupWorker;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import org.springframework.jdbc.core.JdbcTemplate;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.INVALID;

/**
 * 按当前库的图像描述或 OCR 提取样图语义，复用已授权的向量检索与筛选管线。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class VisualLookupServiceImpl implements VisualLookupService {
    private static final int MAX=12*1024*1024;
    private final KnowledgeBaseService libraries;
    private final IndexWorkspaceService workspace;
    private final KnowledgeSearchService search;
    private final JdbcTemplate db;
    private final WorkloadService workload;
    private final ResourceUsageService resources;
    private final KnowledgeSearchMapper mapper;

    /** 只比较有效、版本匹配并至少有一片启用内容的独立图片。 */
    @Override
    public VisualLookupResult appearance(UUID owner,UUID library,InputStream sample,Integer topK) {
        var kb=libraries.find(owner,library);
        int limit=topK==null?5:topK;
        if(limit<1||limit>20) throw INVALID.error("检索条数须为 1 至 20");
        return workload.search(owner,()->{
            float[] features;
            try {
                features=VisualLookupFeatures.extract(sample);
            } catch(IOException ex) {
                throw INVALID.error("不能读取图片，请检查文件内容");
            }
            resources.search(owner);
            var schema=VisualLookupWorker.quotedSchema(mapper.findVectorExtensionSchema());
            String scope="""
                FROM knowledge_effective_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id
                LEFT JOIN knowledge_image_signature s ON s.document_id=d.id AND s.file_version=d.indexed_version
                WHERE b.id=? AND b.owner_account_id=? AND d.indexed_at IS NOT NULL AND d.format IN ('PNG','JPEG')
                AND d.embedding_provider=? AND d.embedding_model=? AND d.embedding_dimensions=?
                AND d.indexed_version=d.source_version
                AND EXISTS(SELECT FROM knowledge_document_chunk c WHERE c.document_id=d.id AND NOT c.disabled)
                """;
            var counts=db.queryForObject("""
                SELECT count(s.appearance),count(*) FILTER(WHERE s.appearance IS NULL AND s.reason IS NULL),count(s.reason)
                """+scope,(rs,n)->new long[]{rs.getLong(1),rs.getLong(2),rs.getLong(3)},library,owner,
                    kb.embeddingProvider(),kb.embeddingModel(),kb.embeddingDimensions());
            var matches=db.query("""
                SELECT d.id,d.file_name,d.indexed_version,s.appearance OPERATOR(%1$s.<=>) CAST(? AS %1$s.vector) AS distance
                %2$s AND s.appearance IS NOT NULL ORDER BY distance,d.id LIMIT ?
                """.formatted(schema,scope),(rs,n)->new VisualLookupResult.Picture(rs.getObject(1,UUID.class),
                    rs.getString(2),rs.getInt(3),Math.clamp(1-rs.getDouble(4),0d,1d)),
                    VisualLookupFeatures.literal(features),library,owner,kb.embeddingProvider(),kb.embeddingModel(),
                    kb.embeddingDimensions(),limit);
            return new VisualLookupResult(matches,counts[0],counts[1],counts[2]);
        });
    }

    /** 读取有限字节并验证格式，样图识别与向量召回各自受原有资源配额限制。 */
    @Override
    public KnowledgeSearchResponse search(UUID owner,UUID library,InputStream sample,Integer topK) throws IOException {
        libraries.find(owner,library);
        if(topK!=null && (topK<1||topK>KnowledgeSearchService.MAX_TOP_K)) throw INVALID.error("检索条数须为 1 至 20");
        byte[] bytes=sample.readNBytes(MAX+1);
        if(bytes.length>MAX) throw INVALID.error("查询样图不能大于 12 MiB");
        String name;
        if(bytes.length>=8 && Arrays.equals(Arrays.copyOf(bytes,8),new byte[]{-119,80,78,71,13,10,26,10})) name="sample.png";
        else if(bytes.length>=3 && bytes[0]==-1 && bytes[1]==-40 && bytes[2]==-1) name="sample.jpg";
        else throw INVALID.error("仅支持 JPEG 或 PNG 格式的查询样图");
        var parsed=workspace.preview(owner,library,name,new ByteArrayInputStream(bytes),1200,0,true,new PageQuery(1,3));
        String text=parsed.records().stream().map(chunk->chunk.content()).collect(Collectors.joining(" ")).strip();
        if(text.isBlank()) throw INVALID.error("样图缺少可识别内容，请配置视觉模型或使用含文字的样图");
        // 不将识别内容当作用户提交的精确表达式。
        if(text.regionMatches(true,0,"expr:",0,5)) text="图片 "+text;
        text=text.substring(0,text.offsetByCodePoints(0,Math.min(KnowledgeSearchService.MAX_QUESTION_LENGTH,
                text.codePointCount(0,text.length()))));
        var filters=new KnowledgeSearchFilters(null,null,List.of("PNG","JPEG"),null,null);
        return search.search(owner,new KnowledgeSearchRequest(null,List.of(library),text,topK,null,filters),Source.PLATFORM);
    }
}
