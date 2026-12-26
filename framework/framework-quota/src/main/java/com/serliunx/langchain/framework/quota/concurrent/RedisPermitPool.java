package com.serliunx.langchain.framework.quota.concurrent;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 使用 Redis 服务器时间原子申请集群与分组并发名额，进程中断后由租约自动回收。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class RedisPermitPool implements AutoCloseable {
    private static final String TIME = """
            local ts = redis.call('TIME')
            local now = ts[1]*1000 + math.floor(ts[2]/1000)
            """;
    private static final DefaultRedisScript<Long> UPDATE = new DefaultRedisScript<>(TIME + """
            local token, mode, ttl = ARGV[1], ARGV[2], tonumber(ARGV[3])
            for i,key in ipairs(KEYS) do
                redis.call('ZREMRANGEBYSCORE',key,'-inf',now)
                if mode=='release' then
                    redis.call('ZREM',key,token)
                elseif mode=='renew' then
                    if not redis.call('ZSCORE',key,token) then return 0 end
                else
                    local cap = tonumber(ARGV[3+i])
                    if cap >= 0 and redis.call('ZCARD',key) >= cap then return 0 end
                end
            end
            if mode~='release' then
                for _,key in ipairs(KEYS) do
                    redis.call('ZADD',key,now+ttl,token)
                    redis.call('PEXPIRE',key,ttl)
                end
            end
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>(TIME + """
            return redis.call('ZCOUNT',KEYS[1],'('..now,'+inf')
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ScheduledThreadPoolExecutor renewal = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("quota-renew-",0).factory());

    /** 创建独立的并发池及续租线程。 */
    public RedisPermitPool(StringRedisTemplate redis) {
        this.redis = redis;
        renewal.setRemoveOnCancelPolicy(true);
    }

    /** 同时申请全局与分组名额，任意一项已满则返回空值。两个键应具有相同的集群哈希标签。 */
    public Permit acquire(String global, long maximum, String group, long limit) {
        var permit = new Permit(List.of(global,group));
        if (!permit.apply("acquire", maximum, limit)) return null;
        permit.heartbeat = renewal.scheduleWithFixedDelay(permit::renew, 20, 20, TimeUnit.SECONDS);
        return permit;
    }

    /** 返回未过期的占用数。 */
    public long count(String key) {
        return redis.execute(COUNT, List.of(key));
    }

    /** 停止当前进程的续租任务。 */
    @Override
    public void close() {
        renewal.shutdownNow();
    }

    public final class Permit implements AutoCloseable {
        private final List<String> keys;
        private final String id = UUID.randomUUID().toString();
        private final AtomicBoolean closed = new AtomicBoolean();
        private ScheduledFuture<?> heartbeat;

        private Permit(List<String> keys) {
            this.keys = keys;
        }

        private boolean apply(String mode, long global, long group) {
            return Long.valueOf(1).equals(redis.execute(UPDATE, keys, id, mode, "90000",
                    String.valueOf(global), String.valueOf(group)));
        }

        private void renew() {
            try {
                if (!closed.get() && !apply("renew",0,0)) heartbeat.cancel(false);
            } catch (RuntimeException ignored) {
                // 短暂断连后在下一周期重试，过期租约不会被重新创建。
            }
        }

        /** 仅释放本次持有的标识，多次关闭无副作用。 */
        @Override
        public void close() {
            if (closed.compareAndSet(false,true)) {
                heartbeat.cancel(false);
                try {
                    apply("release",0,0);
                } catch (RuntimeException ignored) {
                    // 断连时由过期机制回收，避免覆盖调用方的业务异常。
                }
            }
        }
    }
}
