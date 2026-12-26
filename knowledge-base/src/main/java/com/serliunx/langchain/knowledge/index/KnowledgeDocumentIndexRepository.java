package com.serliunx.langchain.knowledge.index;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentChunkEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeBaseMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentChunkMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 使用知识库文档行持久化索引任务，并以领取标识和租约控制结果发布。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Repository
public class KnowledgeDocumentIndexRepository {

    private static final String PENDING = "PENDING";
    private static final String PROCESSING = "PROCESSING";
    private static final String READY = "READY";
    private static final String FAILED = "FAILED";

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeDocumentChunkMapper chunkMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeIndexSettingsResolver indexSettingsResolver;
    private final WorkloadService workload;

    /**
     * 创建文档索引任务和切片的持久化组件。
     *
     * @param documentMapper 文档状态和租约的数据访问组件
     * @param chunkMapper 文档切片的数据访问组件
     * @param knowledgeBaseMapper 提供历史文档所需的知识库设置
     * @param indexSettingsResolver 合并和校验历史任务缺失的索引参数
     * @param workload 在同一事务内公平分配索引并发名额
     */
    public KnowledgeDocumentIndexRepository(KnowledgeDocumentMapper documentMapper, KnowledgeDocumentChunkMapper chunkMapper,
                                            KnowledgeBaseMapper knowledgeBaseMapper,
                                            KnowledgeIndexSettingsResolver indexSettingsResolver,
                                            WorkloadService workload) {
        this.workload = workload;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.indexSettingsResolver = indexSettingsResolver;
    }

    /**
     * 领取一个到期的待处理任务或超时任务，为成功领取者分配新的标识和租约。
     *
     * @param now 本次轮询的时刻
     * @param leaseDuration 单次领取的租约时长
     * @param maxAttempts 每个文档最多可被领取的次数
     * @return 领取成功的文档任务，没有可领取记录时返回空值
     * @throws IllegalArgumentException 租约或最大尝试次数不为正数时抛出
     */
    @Transactional
    public Optional<Claim> claimNext(Instant now, Duration leaseDuration, int maxAttempts) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("文档索引最大尝试次数必须为正数");
        }
        OffsetDateTime currentTime = utc(now);
        OffsetDateTime leaseUntil = leaseUntil(now, leaseDuration);
        failExhaustedClaims(currentTime, maxAttempts);
        UUID taskId = workload.next(false, currentTime, maxAttempts);
        if (taskId == null) return Optional.empty();

        var candidate = documentMapper.selectOne(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .select(KnowledgeDocumentEntity::getId, KnowledgeDocumentEntity::getKnowledgeBaseId,
                        KnowledgeDocumentEntity::getFormat, KnowledgeDocumentEntity::getAttemptCount,
                        KnowledgeDocumentEntity::getEmbeddingInputVersion, KnowledgeDocumentEntity::getStorageBucket)
                .eq(KnowledgeDocumentEntity::getId, taskId));

        if (candidate == null) return Optional.empty();
        UUID claimId = UUID.randomUUID();
        int attempts = candidate.getAttemptCount() + 1;
        int changed = documentMapper.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .eq(KnowledgeDocumentEntity::getId, candidate.getId())
                .eq(KnowledgeDocumentEntity::getAttemptCount, candidate.getAttemptCount())
                .apply("NOT paused AND review_state IN ('APPROVED','PUBLISHED')")
                .and(eligible -> eligible.eq(KnowledgeDocumentEntity::getStatus, PENDING)
                        .le(KnowledgeDocumentEntity::getNextAttemptAt, currentTime)
                        .or(expired -> expired.eq(KnowledgeDocumentEntity::getStatus, PROCESSING)
                                .le(KnowledgeDocumentEntity::getLeaseUntil, currentTime)))
                .set(KnowledgeDocumentEntity::getStatus, PROCESSING)
                .set(KnowledgeDocumentEntity::getAttemptCount, attempts)
                .set(KnowledgeDocumentEntity::getClaimId, claimId)
                .set(KnowledgeDocumentEntity::getLeaseUntil, leaseUntil)
                .set(KnowledgeDocumentEntity::getIndexStage, KnowledgeIndexStage.PARSING.name())
                .set(KnowledgeDocumentEntity::getIndexProcessedChunks, 0)
                .set(KnowledgeDocumentEntity::getIndexTotalChunks, null)
                .set(KnowledgeDocumentEntity::getIndexProgressAt, currentTime)
                .set(KnowledgeDocumentEntity::getLastError, null));
        if (changed == 1) {
            return Optional.of(new Claim(candidate.getId(), candidate.getKnowledgeBaseId(),
                    candidate.getFormat(), claimId, attempts, candidate.getEmbeddingInputVersion(),
                    candidate.getStorageBucket()));
        }
        return Optional.empty();
    }

    /**
     * 读取当前领取文档的索引快照，并为缺少快照的历史任务保存有效设置。
     *
     * @param claim 当前领取凭据
     * @param now 核对租约时使用的时刻
     * @return 索引设置，领取已失效或文档已删除时返回空值
     * @throws ApiException 历史任务的索引设置无效时抛出
     */
    @Transactional
    public Optional<KnowledgeIndexSettings> resolveClaimSettings(Claim claim, Instant now) {
        OffsetDateTime currentTime = utc(now);
        // 锁定文档直至快照写入，避免同一次领取的并发解析覆盖已保存的参数。
        var document = documentMapper.selectOne(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .select(KnowledgeDocumentEntity::getId, KnowledgeDocumentEntity::getEmbeddingProvider,
                        KnowledgeDocumentEntity::getEmbeddingModel,
                        KnowledgeDocumentEntity::getEmbeddingDimensions, KnowledgeDocumentEntity::getChunkSizeCharacters,
                        KnowledgeDocumentEntity::getChunkOverlapCharacters)
                .eq(KnowledgeDocumentEntity::getId, claim.documentId())
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId, claim.knowledgeBaseId())
                .eq(KnowledgeDocumentEntity::getStatus, PROCESSING)
                .eq(KnowledgeDocumentEntity::getClaimId, claim.claimId())
                .eq(KnowledgeDocumentEntity::getEmbeddingInputVersion, claim.embeddingInputVersion())
                .gt(KnowledgeDocumentEntity::getLeaseUntil, currentTime)
                .last("FOR UPDATE"));
        if (document == null) {
            return Optional.empty();
        }

        String provider = document.getEmbeddingProvider();
        String model = document.getEmbeddingModel();
        Integer dimensions = document.getEmbeddingDimensions();
        Integer chunkSize = document.getChunkSizeCharacters();
        Integer chunkOverlap = document.getChunkOverlapCharacters();
        if (provider != null && model != null && dimensions != null && chunkSize != null && chunkOverlap != null) {
            return Optional.of(new KnowledgeIndexSettings(provider, model, dimensions, chunkSize, chunkOverlap));
        }

        var knowledgeBase = knowledgeBaseMapper.selectById(claim.knowledgeBaseId());
        if (knowledgeBase == null) {
            return Optional.empty();
        }
        var settings = indexSettingsResolver.resolve(provider, model, dimensions, chunkSize, chunkOverlap,
                indexSettingsResolver.forKnowledgeBase(knowledgeBase));
        int changed = documentMapper.update(activeClaim(claim, currentTime)
                .set(KnowledgeDocumentEntity::getEmbeddingProvider, settings.embeddingProvider())
                .set(KnowledgeDocumentEntity::getEmbeddingModel, settings.embeddingModel())
                .set(KnowledgeDocumentEntity::getEmbeddingDimensions, settings.embeddingDimensions())
                .set(KnowledgeDocumentEntity::getChunkSizeCharacters, settings.chunkSizeCharacters())
                .set(KnowledgeDocumentEntity::getChunkOverlapCharacters, settings.chunkOverlapCharacters()));
        return changed == 1 ? Optional.of(settings) : Optional.empty();
    }

    /**
     * 更新尚未过期的索引任务阶段和切片计数，并为当前领取续租。
     *
     * @param claim 待续租的任务领取凭据
     * @param stage 索引工作阶段
     * @param processedChunks 本次已成功生成向量的切片数
     * @param totalChunks 本次切片总数，切片完成前为空
     * @param now 本次更新进度的时刻
     * @param leaseDuration 从续租时刻开始的租约时长
     * @return 更新成功时返回 {@code true}，领取已失效或文档已删除时返回 {@code false}
     * @throws IllegalArgumentException 租约时长不为正数时抛出
     */
    public boolean advanceProgress(Claim claim, KnowledgeIndexStage stage, int processedChunks, Integer totalChunks,
                                   Instant now, Duration leaseDuration) {
        OffsetDateTime currentTime = utc(now);
        return documentMapper.update(activeClaim(claim, currentTime)
                .set(KnowledgeDocumentEntity::getIndexStage, stage.name())
                .set(KnowledgeDocumentEntity::getIndexProcessedChunks, processedChunks)
                .set(KnowledgeDocumentEntity::getIndexTotalChunks, totalChunks)
                .set(KnowledgeDocumentEntity::getIndexProgressAt, currentTime)
                .set(KnowledgeDocumentEntity::getLeaseUntil, leaseUntil(now, leaseDuration))) == 1;
    }

    /**
     * 核对当前领取凭据，在同一事务中替换切片并发布已就绪的文档索引。
     *
     * @param claim 索引任务的领取凭据
     * @param profile 生成这些向量使用的模型配置
     * @param chunks 待发布的有序文档切片
     * @param now 本次发布的时刻
     * @return 发布成功时返回 {@code true}，领取已失效、文档已删除或模型和快照不符时返回 {@code false}
     * @throws IllegalArgumentException 切片为空、编号不连续或向量与声明的维度不一致时抛出
     */
    @Transactional
    public boolean complete(Claim claim, EmbeddingProfile profile, List<Chunk> chunks, Instant now) {
        validateChunks(chunks, profile.dimensions());
        OffsetDateTime currentTime = utc(now);
        int changed = documentMapper.update(activeClaim(claim, currentTime)
                .and(snapshot -> snapshot.isNull(KnowledgeDocumentEntity::getEmbeddingProvider)
                        .or().eq(KnowledgeDocumentEntity::getEmbeddingProvider, profile.provider()))
                .and(snapshot -> snapshot.isNull(KnowledgeDocumentEntity::getEmbeddingModel)
                        .or().eq(KnowledgeDocumentEntity::getEmbeddingModel, profile.model()))
                .and(snapshot -> snapshot.isNull(KnowledgeDocumentEntity::getEmbeddingDimensions)
                        .or().eq(KnowledgeDocumentEntity::getEmbeddingDimensions, profile.dimensions()))
                .set(KnowledgeDocumentEntity::getStatus, READY)
                .setSql("search_revision = gen_random_uuid()")
                .set(KnowledgeDocumentEntity::getIndexedAt, currentTime)
                .set(KnowledgeDocumentEntity::getChunkCount, chunks.size())
                .set(KnowledgeDocumentEntity::getIndexStage, null)
                .set(KnowledgeDocumentEntity::getIndexProcessedChunks, chunks.size())
                .set(KnowledgeDocumentEntity::getIndexTotalChunks, chunks.size())
                .set(KnowledgeDocumentEntity::getIndexProgressAt, currentTime)
                .set(KnowledgeDocumentEntity::getEmbeddingProvider, profile.provider())
                .set(KnowledgeDocumentEntity::getEmbeddingModel, profile.model())
                .set(KnowledgeDocumentEntity::getEmbeddingDimensions, profile.dimensions())
                .set(KnowledgeDocumentEntity::getClaimId, null)
                .set(KnowledgeDocumentEntity::getLeaseUntil, null)
                .set(KnowledgeDocumentEntity::getLastError, null));
        if (changed != 1) {
            return false;
        }

        if (Boolean.TRUE.equals(documentMapper.selectById(claim.documentId()).getCurated())) {
            for (Chunk chunk : chunks) {
                int count = chunkMapper.update(Wrappers.<KnowledgeDocumentChunkEntity>lambdaUpdate()
                        .set(KnowledgeDocumentChunkEntity::getEmbedding, chunk.embedding(),
                                "typeHandler=com.serliunx.langchain.knowledge.index.PgVectorTypeHandler")
                        .eq(KnowledgeDocumentChunkEntity::getDocumentId, claim.documentId())
                        .eq(KnowledgeDocumentChunkEntity::getChunkIndex, chunk.index()));
                if (count != 1) throw new IllegalStateException("人工切片位置已变动");
            }
            return true;
        }
        chunkMapper.delete(Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                .eq(KnowledgeDocumentChunkEntity::getDocumentId, claim.documentId()));
        for (Chunk chunk : chunks) {
            var entity = new KnowledgeDocumentChunkEntity();
            entity.setDocumentId(claim.documentId());
            entity.setChunkIndex(chunk.index());
            entity.setContent(chunk.content());
            entity.setHeadingPath(chunk.headingPath());
            entity.setPageNumber(chunk.pageNumber());
            entity.setSheetName(chunk.sheetName());
            entity.setCellRange(chunk.cellRange());
            entity.setEmbedding(chunk.embedding());
            chunkMapper.insert(entity);
        }
        return true;
    }

    /**
     * 记录当前领取的失败结果，并按照是否可重试及剩余次数安排下一次尝试。
     *
     * @param claim 索引任务的领取凭据
     * @param message 可公开展示的失败说明
     * @param retryable 是否允许重试该失败
     * @param now 本次失败的时刻
     * @param retryAt 允许重试时下一次可领取的时刻
     * @param maxAttempts 每个文档最多可被领取的次数
     * @return 写回成功时返回 {@code true}，领取已失效或文档已删除时返回 {@code false}
     */
    public boolean fail(Claim claim, String message, boolean retryable, Instant now, Instant retryAt, int maxAttempts) {
        boolean retry = retryable && claim.attemptCount() < maxAttempts;
        OffsetDateTime currentTime = utc(now);
        var update = activeClaim(claim, currentTime)
                .set(KnowledgeDocumentEntity::getStatus, retry ? PENDING : FAILED)
                .set(KnowledgeDocumentEntity::getIndexStage, null)
                .set(KnowledgeDocumentEntity::getIndexProgressAt, currentTime)
                .set(KnowledgeDocumentEntity::getLastError, message)
                .set(KnowledgeDocumentEntity::getClaimId, null)
                .set(KnowledgeDocumentEntity::getLeaseUntil, null);
        if (retry) {
            update.set(KnowledgeDocumentEntity::getNextAttemptAt, utc(retryAt))
                    .set(KnowledgeDocumentEntity::getIndexProcessedChunks, 0)
                    .set(KnowledgeDocumentEntity::getIndexTotalChunks, null);
        }
        return documentMapper.update(update) == 1;
    }

    /** 模型暂时没有名额时归还任务，保留已发布索引并退还本次尝试。 */
    public void defer(Claim claim, Instant now) {
        documentMapper.update(activeClaim(claim, utc(now))
                .set(KnowledgeDocumentEntity::getStatus, PENDING)
                .set(KnowledgeDocumentEntity::getAttemptCount, claim.attemptCount()-1)
                .set(KnowledgeDocumentEntity::getClaimId, null)
                .set(KnowledgeDocumentEntity::getLeaseUntil, null)
                .set(KnowledgeDocumentEntity::getIndexStage, null)
                .set(KnowledgeDocumentEntity::getIndexProgressAt, utc(now))
                .set(KnowledgeDocumentEntity::getIndexProcessedChunks, 0)
                .set(KnowledgeDocumentEntity::getIndexTotalChunks, null)
                .set(KnowledgeDocumentEntity::getNextAttemptAt, utc(now.plusSeconds(5))));
    }

    private void failExhaustedClaims(OffsetDateTime now, int maxAttempts) {
        documentMapper.update(Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .ge(KnowledgeDocumentEntity::getAttemptCount, maxAttempts)
                .apply("NOT paused AND review_state IN ('APPROVED','PUBLISHED')")
                .and(exhausted -> exhausted.eq(KnowledgeDocumentEntity::getStatus, PENDING)
                        .or(expired -> expired.eq(KnowledgeDocumentEntity::getStatus, PROCESSING)
                                .le(KnowledgeDocumentEntity::getLeaseUntil, now)))
                .set(KnowledgeDocumentEntity::getStatus, FAILED)
                .set(KnowledgeDocumentEntity::getIndexStage, null)
                .set(KnowledgeDocumentEntity::getIndexProgressAt, now)
                .set(KnowledgeDocumentEntity::getClaimId, null)
                .set(KnowledgeDocumentEntity::getLeaseUntil, null)
                .set(KnowledgeDocumentEntity::getLastError, "文档索引已达到最大尝试次数"));
    }

    private static LambdaUpdateWrapper<KnowledgeDocumentEntity> activeClaim(Claim claim, OffsetDateTime now) {
        return Wrappers.<KnowledgeDocumentEntity>lambdaUpdate()
                .eq(KnowledgeDocumentEntity::getId, claim.documentId())
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId, claim.knowledgeBaseId())
                .eq(KnowledgeDocumentEntity::getStatus, PROCESSING)
                .eq(KnowledgeDocumentEntity::getClaimId, claim.claimId())
                .eq(KnowledgeDocumentEntity::getEmbeddingInputVersion, claim.embeddingInputVersion())
                .gt(KnowledgeDocumentEntity::getLeaseUntil, now);
    }

    /** 返回受保护文档的人工切片，普通文档返回空列表以便按原文件切分。 */
    public List<KnowledgeDocumentChunker.TextChunk> curated(UUID documentId) {
        var document = documentMapper.selectById(documentId);
        if (document == null || !Boolean.TRUE.equals(document.getCurated())) return List.of();
        return chunkMapper.selectList(Wrappers.<KnowledgeDocumentChunkEntity>lambdaQuery()
                .select(KnowledgeDocumentChunkEntity::getContent, KnowledgeDocumentChunkEntity::getHeadingPath,
                        KnowledgeDocumentChunkEntity::getPageNumber, KnowledgeDocumentChunkEntity::getSheetName,
                        KnowledgeDocumentChunkEntity::getCellRange)
                .eq(KnowledgeDocumentChunkEntity::getDocumentId, documentId)
                .orderByAsc(KnowledgeDocumentChunkEntity::getChunkIndex)).stream()
                .map(row -> new KnowledgeDocumentChunker.TextChunk(row.getContent(), row.getHeadingPath(),
                        row.getPageNumber(), row.getSheetName(), row.getCellRange())).toList();
    }

    private static void validateChunks(List<Chunk> chunks, int dimensions) {
        if (chunks.isEmpty() || dimensions < 1) {
            throw new IllegalArgumentException("文档索引必须包含切片和有效的向量维度");
        }
        for (int index = 0; index < chunks.size(); index++) {
            Chunk chunk = chunks.get(index);
            if (chunk.index() != index || chunk.embedding().length != dimensions) {
                throw new IllegalArgumentException("文档切片编号或向量维度不一致");
            }
        }
    }

    private static OffsetDateTime leaseUntil(Instant now, Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("文档索引租约时长必须为正数");
        }
        return utc(now.plus(duration));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /**
     * 保存索引工作进程当前领取的任务信息。
     *
     * @param documentId 文档标识
     * @param knowledgeBaseId 所属知识库标识
     * @param format 原文件格式
     * @param claimId 本次领取的唯一标识
     * @param attemptCount 累计领取次数
     * @param embeddingInputVersion 文档保存的向量输入版本
     * @param storageBucket 原文件所在的对象存储桶，本地文件为 {@code null}
     */
    public record Claim(UUID documentId, UUID knowledgeBaseId, String format, UUID claimId, int attemptCount,
                        int embeddingInputVersion, String storageBucket) {

        /**
         * 构造读取本地原文件的领取信息。
         *
         * @param documentId 文档标识
         * @param knowledgeBaseId 所属知识库标识
         * @param format 原文件格式
         * @param claimId 本次领取标识
         * @param attemptCount 累计领取次数
         * @param embeddingInputVersion 文档保存的向量输入版本
         */
        public Claim(UUID documentId, UUID knowledgeBaseId, String format, UUID claimId, int attemptCount,
                     int embeddingInputVersion) {
            this(documentId, knowledgeBaseId, format, claimId, attemptCount, embeddingInputVersion, null);
        }

        /**
         * 构造使用原始文本输入的历史任务领取信息。
         *
         * @param documentId 文档标识
         * @param knowledgeBaseId 所属知识库标识
         * @param format 原文件格式
         * @param claimId 本次领取标识
         * @param attemptCount 累计领取次数
         */
        public Claim(UUID documentId, UUID knowledgeBaseId, String format, UUID claimId, int attemptCount) {
            this(documentId, knowledgeBaseId, format, claimId, attemptCount, KnowledgeEmbeddingInput.RAW_VERSION);
        }
    }

    /**
     * 记录生成索引向量所使用的模型及维度。
     *
     * @param provider 向量模型提供方
     * @param model 向量模型名称
     * @param dimensions 向量分量数
     */
    public record EmbeddingProfile(String provider, String model, int dimensions) {
    }

    /**
     * 封装待写入索引的单个文档切片及其向量。
     *
     * @param index 从零开始的文档内位置
     * @param content 切片正文
     * @param headingPath 切片所在的标题路径
     * @param embedding 正文对应的向量分量
     * @param pageNumber PDF 页码
     * @param sheetName Excel 工作表名称
     * @param cellRange Excel 单元格范围
     */
    public record Chunk(int index, String content, String headingPath, float[] embedding,
                        Integer pageNumber, String sheetName, String cellRange) {

        /**
         * 创建仅提供正文和标题定位的切片。
         *
         * @param index 从零开始的文档内位置
         * @param content 切片正文
         * @param headingPath 切片所在的标题路径
         * @param embedding 正文对应的向量分量
         */
        public Chunk(int index, String content, String headingPath, float[] embedding) {
            this(index, content, headingPath, embedding, null, null, null);
        }
    }
}
