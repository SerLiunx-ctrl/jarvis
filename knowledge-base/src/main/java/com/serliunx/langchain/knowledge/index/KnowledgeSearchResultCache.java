package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchSettings;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper.SearchRevision;
import com.serliunx.langchain.knowledge.metrics.KnowledgeSearchMetricsRecorder.CacheUse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 按账号、检索范围、文档版本和请求参数复用完整的知识库检索结果。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Slf4j
@Component
@EnableConfigurationProperties(KnowledgeSearchResultCache.Properties.class)
public class KnowledgeSearchResultCache {

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final Properties properties;

    KnowledgeSearchResultCache(StringRedisTemplate redis, ObjectMapper mapper, Properties properties) {
        this.redis = redis;
        this.mapper = mapper;
        this.properties = properties;
    }

    /**
     * 判断是否配置了有效的检索缓存时间。
     *
     * @return 缓存生效时返回 {@code true}
     */
    public boolean enabled() {
        return !properties.ttl().isZero();
    }

    /**
     * 复用缓存或执行检索。同一版本的并发请求优先返回首个成功写入的结果。
     *
     * @param ownerAccountId 已校验的所属账号
     * @param libraries 已校验的知识库及其生效设置
     * @param revisions 相同范围的知识库及文档版本
     * @param question 与实际检索一致的问题文本
     * @param settings 按知识库排序的有效检索策略和筛选
     * @param observe 上报本次 Redis 缓存访问结果
     * @param load 检索函数，异常由调用方正常处理
     * @return 已缓存的结果或新计算的结果
     */
    public KnowledgeSearchResponse getOrLoad(UUID ownerAccountId, List<KnowledgeBaseResponse> libraries,
                                             List<SearchRevision> revisions, String question, List<KnowledgeSearchSettings> settings, Consumer<CacheUse> observe,
                                             Supplier<KnowledgeSearchResponse> load) {
        if (!enabled() || revisions.size() != libraries.size()) {
            return load.get();
        }

        String key;
        try {
            key = cacheKey(ownerAccountId, libraries, revisions, question, settings);
            var hit = read(key);
            if (hit != null) {
                observe.accept(CacheUse.HIT);
                return hit;
            }
        } catch (DataAccessException | JacksonException exception) {
            log.debug("读取检索缓存失败，异常类型为 {}", exception.getClass().getSimpleName());
            observe.accept(CacheUse.ERROR);
            return load.get();
        }

        observe.accept(CacheUse.MISS);
        var result = load.get();
        try {
            Boolean stored = redis.opsForValue().setIfAbsent(key, mapper.writeValueAsString(result), properties.ttl());
            if (Boolean.FALSE.equals(stored)) {
                var accepted = read(key);
                if (accepted != null) {
                    return accepted;
                }
            }
        } catch (DataAccessException | JacksonException exception) {
            log.debug("写入检索缓存失败，异常类型为 {}", exception.getClass().getSimpleName());
            observe.accept(CacheUse.ERROR);
        }
        return result;
    }

    private KnowledgeSearchResponse read(String key) {
        String stored = redis.opsForValue().get(key);
        return stored == null ? null : mapper.readValue(stored, KnowledgeSearchResponse.class);
    }

    private String cacheKey(UUID ownerAccountId, List<KnowledgeBaseResponse> libraries,
                            List<SearchRevision> revisions, String question, List<KnowledgeSearchSettings> settings) {
        byte[] identity = mapper.writeValueAsBytes(List.of(ownerAccountId, libraries, revisions, question, settings));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity);
            return properties.keyPrefix() + "v32:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前运行环境不支持 SHA-256", exception);
        }
    }

    @ConfigurationProperties("jarvis.knowledge.search-cache")
    record Properties(Duration ttl, String keyPrefix) {
        Properties {
            Assert.isTrue(ttl != null && !ttl.isNegative(), "检索缓存时长须大于或等于零");
            Assert.hasText(keyPrefix, "检索缓存键前缀不能为空");
        }
    }
}
