package com.serliunx.langchain.knowledge.index;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.knowledge.dto.ModelDirectory.Intelligence;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.EmbeddingProfile;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentChunkMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeModelService;
import com.serliunx.langchain.knowledge.service.ResourceUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 在文档快照中按语义聚合相邻句子，复用输入及配置均一致的已发布向量。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@RequiredArgsConstructor
public class IndexIntelligence {
    private final KnowledgeModelService models;
    private final ResourceUsageService usage;
    private final KnowledgeDocumentChunker chunker;
    private final KnowledgeDocumentChunkMapper chunks;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeEmbeddingClient embeddings;
    private final com.serliunx.langchain.knowledge.metrics.EmbeddingRate rate;
    private final KnowledgeDocumentIndexProperties props;
    private final DocumentProcessing processing;

    Intelligence settings(UUID base) {
        return models.settings(base);
    }

    /** 在已校验归属并占用手工索引并发名额的请求中，按知识库当前参数预览切片，不写入索引。 */
    public List<TextChunk> preview(UUID owner, UUID library, KnowledgeIndexSettings config, InputStream source,
                                   String format, int maxBytes) {
        try {
            return split(owner, settings(library), config.embeddingProfile(), source, format, maxBytes,
                    config.chunkSizeCharacters(), config.chunkOverlapCharacters(), null,null,null);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    List<TextChunk> split(UUID owner, Intelligence config, EmbeddingProfile profile, InputStream source, String format,
                          int maxBytes, int size, int overlap, Runnable progress,UUID document,UUID claim) throws IOException {
        var rules=processing.settings(config.knowledgeBaseId()).rules();
        var session=new ProcessingSession(rules,false);
        ImageInsight image = !Set.of("BLOCK","MASK").contains(rules.sensitiveMode())
                && (config.visionModelId()!=null || config.ocrModelId()!=null)
                ? new ImageInsight(config,models,()->usage.ocrPage(owner)) : null;
        var correction=processing.correction(document,false);
        if (correction!=null) {
            source=new java.io.ByteArrayInputStream(correction.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            format="MARKDOWN";
        }
        boolean semantic = config.semantic() && !Set.of("XLS","XLSX","CSV").contains(format);
        List<TextChunk> original;
        try {
            original=chunker.split(owner,source,format,maxBytes,size,semantic ? 0 : overlap,props.maxChunksPerDocument(),progress,image,session);
        } finally {
            processing.report(document,claim,session);
        }
        if (!semantic) return original;
        return semantic(original,size,overlap,config.semanticThreshold(),props.maxChunksPerDocument(),
                props.embeddingBatchSize(),batch -> embeddings.embed(profile,batch));
    }

    Incremental prepare(Intelligence config, UUID documentId, EmbeddingProfile profile, int version) {
        var existing=new HashMap<String,float[]>();
        if (config.incremental() && documents.exists(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getId,documentId).isNotNull(KnowledgeDocumentEntity::getIndexedAt)
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,config.knowledgeBaseId())
                .eq(KnowledgeDocumentEntity::getEmbeddingProvider,profile.provider())
                .eq(KnowledgeDocumentEntity::getEmbeddingModel,profile.model())
                .eq(KnowledgeDocumentEntity::getEmbeddingDimensions,profile.dimensions())
                .eq(KnowledgeDocumentEntity::getEmbeddingInputVersion,version))) {
            var query=Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                    .select(KnowledgeDocumentChunkEntity::getHeadingPath,KnowledgeDocumentChunkEntity::getContent,
                            KnowledgeDocumentChunkEntity::getEmbedding)
                    .eq(KnowledgeDocumentChunkEntity::getDocumentId,documentId);
            chunks.selectList(query,ctx -> {
                var row=ctx.getResultObject();
                if (row.getEmbedding()!=null && row.getEmbedding().length==profile.dimensions()) {
                    String key=KnowledgeEmbeddingInput.document(version,profile.model(),row.getHeadingPath(),row.getContent());
                    existing.putIfAbsent(key,row.getEmbedding());
                }
            });
        }
        return new Incremental(existing, texts -> {
            var generated=embeddings.embed(profile,texts);
            rate.record(generated.size());
            return generated;
        });
    }

    record Incremental(Map<String,float[]> previous, Function<List<String>,List<float[]>> request) {
        List<float[]> vectors(List<String> input) {
            var missing=input.stream().filter(text->!previous.containsKey(text)).distinct().toList();
            if (!missing.isEmpty()) {
                var fresh=request.apply(missing);
                for (int i=0;i<missing.size();i++) previous.put(missing.get(i),fresh.get(i));
            }
            return input.stream().map(previous::get).toList();
        }
    }

    private static final Pattern SENTENCES=Pattern.compile("(?<=[。！？；!?;])|(?<=\\.)\\s+|\\n{2,}");
    private static final int MAX_UNITS=32_000;

    // 句子向量批量生成并滚动释放。最终内容切片保留原始段落、标题及 PDF 页码。
    static List<TextChunk> semantic(List<TextChunk> originals,int size,int overlap,double threshold,int maxChunks,
                                    int batch,Function<List<String>,List<float[]>> embed) {
        record Unit(TextChunk source,String value) {}
        var units=new ArrayList<Unit>();
        for (var part:originals) {
            String body=part.content();
            var splitter=SENTENCES.matcher(body);
            int last=0;
            while (splitter.find()) {
                int end=splitter.end();
                if (end-last<16 && end<body.length()) continue;
                String value=body.substring(last,end);
                if (!value.isBlank()) units.add(new Unit(part,value));
                if (units.size()>MAX_UNITS) throw new InvalidDocumentException("语义分句过多，请分卷上传或关闭语义切片");
                last=end;
            }
            if (last<body.length() && !body.substring(last).isBlank()) units.add(new Unit(part,body.substring(last)));
            if (units.size()>MAX_UNITS) throw new InvalidDocumentException("语义分句过多，请分卷上传或关闭语义切片");
        }
        var output=new Segments(size,overlap,maxChunks);
        float[] previous=null;
        TextChunk last=null;
        for (int start=0;start<units.size();start+=batch) {
            var group=units.subList(start,Math.min(start+batch,units.size()));
            var vectors=embed.apply(group.stream().map(Unit::value).toList());
            for (int i=0;i<group.size();i++) {
                var current=group.get(i);
                var source=current.source();
                var vector=vectors.get(i);
                boolean newPage=last!=null&&!Objects.equals(source.pageNumber(),last.pageNumber());
                boolean heading=last!=null&&!Objects.equals(source.headingPath(),last.headingPath());
                if (last!=null && (newPage || heading || cosine(previous,vector)<threshold)) output.flush();
                if (newPage) output.forgetOverlap();
                String text=current.value();
                if (last!=null && last!=source && !output.buffer.isEmpty()) text="\n\n"+text;
                output.append(source,text);
                previous=vector;
                last=source;
            }
        }
        output.flush();
        if (output.result.isEmpty()) throw new InvalidDocumentException("文档没有可索引的文本");
        return List.copyOf(output.result);
    }

    private static double cosine(float[] x,float[] y) {
        double dot=0,left=0,right=0;
        for (int i=0;i<x.length;i++) {
            dot+=(double)x[i]*y[i];
            left+=(double)x[i]*x[i];
            right+=(double)y[i]*y[i];
        }
        return dot/Math.sqrt(left*right);
    }

    private static final class Segments {
        private final int size;
        private final int overlap;
        private final int maximum;
        private final List<TextChunk> result=new ArrayList<>();
        private final StringBuilder buffer=new StringBuilder();
        private int count;
        private int total;
        private String tail="";
        private TextChunk source;

        Segments(int size,int overlap,int maximum) {
            this.size=size;
            this.overlap=overlap;
            this.maximum=maximum;
        }

        void forgetOverlap() {
            tail="";
        }

        void append(TextChunk current,String text) {
            int from=0;
            int length=text.codePointCount(0,text.length());
            if (count>0 && count+length>size) flush();
            while (length>0) {
                if (count==0) {
                    source=current;
                    buffer.append(tail);
                    count=tail.codePointCount(0,tail.length());
                }
                int n=Math.min(length,size-count);
                int end=text.offsetByCodePoints(from,n);
                buffer.append(text,from,end);
                count+=n;
                length-=n;
                from=end;
                if (count==size) flush();
            }
        }

        void flush() {
            if (!buffer.isEmpty()) {
                var text=buffer.toString();
                if (result.size()>=maximum || text.length()>32*1024*1024-total) {
                    throw new InvalidDocumentException("语义切片数量或字符超限，请降低重叠或分卷上传");
                }
                if (!text.isBlank()) {
                    result.add(new TextChunk(text,source.headingPath(),source.pageNumber(),source.sheetName(),source.cellRange()));
                    total+=text.length();
                    tail=text.substring(text.offsetByCodePoints(text.length(),-Math.min(overlap,count)));
                }
                buffer.setLength(0);
                count=0;
            }
        }
    }
}
