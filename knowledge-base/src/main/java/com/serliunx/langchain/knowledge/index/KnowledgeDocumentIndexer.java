package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.TextChunk;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.Chunk;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentIndexRepository.Claim;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import com.serliunx.langchain.knowledge.mapper.KnowledgeFileMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 逐个领取待索引文档，按文档快照切分原文并生成向量，在有效租约内提交完整索引。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "jarvis.knowledge.index", name = "enabled", havingValue = "true", matchIfMissing = true)
public class KnowledgeDocumentIndexer {

    private static final int DEFAULT_DOCUMENT_BYTE_LIMIT = 10 * 1024 * 1024;
    private static final long MAX_VECTOR_ELEMENTS = 24_000_000;
    private static final Duration FIRST_RETRY_DELAY = Duration.ofSeconds(30);
    private static final Duration SUBSEQUENT_RETRY_DELAY = Duration.ofMinutes(2);

    private final KnowledgeDocumentIndexRepository repository;
    private final KnowledgeDocumentStorage storage;
    private final KnowledgeFileMapper fileMapper;
    private final KnowledgeDocumentChunker chunker;
    private final KnowledgeEmbeddingClient embeddingClient;
    private final KnowledgeDocumentIndexProperties properties;
    private final int maxDocumentBytes;

    KnowledgeDocumentIndexer(KnowledgeDocumentIndexRepository repository, KnowledgeDocumentStorage storage,
                              KnowledgeFileMapper fileMapper,
                              KnowledgeDocumentChunker chunker, KnowledgeEmbeddingClient embeddingClient,
                              KnowledgeDocumentIndexProperties properties, KnowledgeEmbeddingProperties embeddingProperties,
                              @Value("${spring.servlet.multipart.max-file-size:10MB}") DataSize uploadLimit) {
        this.repository = repository;
        this.storage = storage;
        this.fileMapper = fileMapper;
        this.chunker = chunker;
        this.embeddingClient = embeddingClient;
        this.properties = properties;
        long uploadBytes = uploadLimit.toBytes();
        this.maxDocumentBytes = uploadBytes < 0 ? DEFAULT_DOCUMENT_BYTE_LIMIT
                : (int) Math.min(uploadBytes, Integer.MAX_VALUE - 1L);
        Duration requestTimeout = embeddingProperties.connectTimeout().plus(embeddingProperties.readTimeout());
        Assert.isTrue(properties.claimLease().compareTo(requestTimeout) > 0,
                "索引任务租约须长于向量请求的连接与读取超时之和");
    }

    /**
     * 轮询待索引任务，在本轮处理上限内顺序执行领取、切分、向量化和发布。
     */
    @Scheduled(fixedDelayString = "${jarvis.knowledge.index.poll-interval:3s}")
    public void poll() {
        try {
            for (int index = 0; index < properties.maxDocumentsPerPoll(); index++) {
                var claim = repository.claimNext(Instant.now(), properties.claimLease(), properties.maxAttempts());
                if (claim.isEmpty()) {
                    return;
                }
                process(claim.get());
            }
        } catch (RuntimeException exception) {
            log.warn("无法领取文档索引任务，异常类型为 {}", exception.getClass().getSimpleName());
        }
    }

    private void process(Claim claim) {
        try {
            index(claim);
        } catch (InvalidDocumentException exception) {
            recordFailure(claim, exception.getMessage(), false);
        } catch (ApiException exception) {
            recordFailure(claim, exception.getReason(), false);
        } catch (NoSuchFileException exception) {
            recordFailure(claim, "找不到文档原文件", false);
        } catch (IOException exception) {
            recordFailure(claim, "读取文档原文件失败", true);
        } catch (KnowledgeEmbeddingException exception) {
            recordFailure(claim, exception.getMessage(), exception.isRetryable());
        } catch (RuntimeException exception) {
            log.warn("处理文档索引失败，文档标识为 {}，异常类型为 {}", claim.documentId(),
                    exception.getClass().getSimpleName());
            recordFailure(claim, "建立文档索引失败", true);
        }
    }

    private void index(Claim claim) throws IOException {
        var settings = repository.resolveClaimSettings(claim, Instant.now());
        if (settings.isEmpty()) {
            return;
        }
        var snapshot = settings.get();
        var sourceFile = fileMapper.selectIndexSource(claim.knowledgeBaseId(), claim.documentId());
        if (sourceFile == null) {
            return;
        }
        List<TextChunk> textChunks;
        try (var source = storage.openFile(sourceFile.getOwnerAccountId(), sourceFile.getId(),
                sourceFile.getLegacyKnowledgeBaseId(), sourceFile.getStorageBucket())) {
            textChunks = chunker.split(source, claim.format(), maxDocumentBytes, snapshot.chunkSizeCharacters(),
                    snapshot.chunkOverlapCharacters(), properties.maxChunksPerDocument(),
                    () -> advance(claim, KnowledgeIndexStage.CHUNKING, 0, null));
        }

        var profile = snapshot.embeddingProfile();
        if ((long) textChunks.size() * profile.dimensions() > MAX_VECTOR_ELEMENTS) {
            recordFailure(claim, "文档片段与向量维度组合超出索引容量", false);
            return;
        }

        int totalChunks = textChunks.size();
        if (!advance(claim, KnowledgeIndexStage.EMBEDDING, 0, totalChunks)) {
            return;
        }
        List<Chunk> indexed = new ArrayList<>(totalChunks);
        for (int start = 0; start < totalChunks; ) {
            int end = start + Math.min(properties.embeddingBatchSize(), totalChunks - start);
            List<TextChunk> batch = textChunks.subList(start, end);
            List<String> inputs = batch.stream()
                    .map(chunk -> KnowledgeEmbeddingInput.document(claim.embeddingInputVersion(), profile.model(),
                            chunk.headingPath(), chunk.content()))
                    .toList();
            List<float[]> vectors = embeddingClient.embed(profile, inputs);
            for (int offset = 0; offset < batch.size(); offset++) {
                TextChunk source = batch.get(offset);
                indexed.add(new Chunk(start + offset, source.content(), source.headingPath(), vectors.get(offset),
                        source.pageNumber(), source.sheetName(), source.cellRange()));
            }
            var stage = end == totalChunks ? KnowledgeIndexStage.PUBLISHING : KnowledgeIndexStage.EMBEDDING;
            if (!advance(claim, stage, end, totalChunks)) {
                return;
            }
            start = end;
        }
        repository.complete(claim, profile, indexed, Instant.now());
    }

    private boolean advance(Claim claim, KnowledgeIndexStage stage, int processedChunks, Integer totalChunks) {
        return repository.advanceProgress(claim, stage, processedChunks, totalChunks, Instant.now(), properties.claimLease());
    }

    private void recordFailure(Claim claim, String message, boolean retryable) {
        Instant now = Instant.now();
        Duration delay = claim.attemptCount() == 1 ? FIRST_RETRY_DELAY : SUBSEQUENT_RETRY_DELAY;
        try {
            repository.fail(claim, message, retryable, now, now.plus(delay), properties.maxAttempts());
        } catch (RuntimeException exception) {
            log.warn("无法记录文档索引失败，文档标识为 {}，异常类型为 {}", claim.documentId(),
                    exception.getClass().getSimpleName());
        }
    }
}
