package com.serliunx.langchain.knowledge.metrics;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.LongStream;

/**
 * 按十秒窗口合并多实例成功生成的索引向量数，统计失败时保留原有索引流程。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
public class EmbeddingRate {
    private final StringRedisTemplate redis;
    private final String prefix;

    /** 使用部署的任务命名空间隔离不同环境。 */
    public EmbeddingRate(StringRedisTemplate redis,@Value("${jarvis.workload.key-prefix:jarvis:knowledge-base:workload:}") String prefix) {
        this.redis=redis;
        this.prefix=prefix+"embedded:";
    }

    /** 累计本批次实际生成的向量，排除检索和增量复用。 */
    public void record(int count) {
        if(count==0) return;
        try {
            var key=prefix+(System.currentTimeMillis()/10000);
            redis.opsForValue().increment(key,count);
            redis.expire(key,Duration.ofMinutes(10));
        } catch(RuntimeException ignored) {
            // 观测数据不可用时不重试向量请求。
        }
    }

    /** 取最近 30 个完整窗口的每秒实际向量化数量，Redis 不可用时返回空值。 */
    public Double rate() {
        long now=System.currentTimeMillis()/10000;
        try {
            List<String> values=redis.opsForValue().multiGet(LongStream.range(now-30,now).mapToObj(i->prefix+i).toList());
            return values==null ? null : values.stream().filter(Objects::nonNull).mapToLong(Long::parseLong).sum()/300.0;
        } catch(RuntimeException ignored) { return null; }
    }
}
