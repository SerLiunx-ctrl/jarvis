package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.model.ModelClient;
import com.serliunx.langchain.framework.model.ModelClient.Endpoint;
import com.serliunx.langchain.framework.quota.concurrent.RedisPermitPool;
import com.serliunx.langchain.knowledge.entity.KnowledgeModelEntity;
import com.serliunx.langchain.knowledge.service.WorkloadService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.util.*;
import java.util.function.Function;

import static com.serliunx.langchain.knowledge.service.ModelApiCode.*;

/**
 * 统一校验模型连接和并发，记录无正文、无凭据的调用统计。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Slf4j
@Component
class ModelRuntime {
    private final RedisPermitPool pool;
    private final WorkloadService workload;
    private final ModelCredentials credentials;
    private final Set<String> origins = new HashSet<>();
    private final JdbcTemplate db;
    private final String prefix;
    final ModelClient client;
    final String ollamaUrl;
    final String defaultProvider;
    final String defaultModel;

    ModelRuntime(WorkloadService workload, StringRedisTemplate redis, ModelCredentials credentials,
                 ObjectMapper json, JdbcTemplate db, @Value("${jarvis.workload.key-prefix}") String prefix,
                 @Value("${jarvis.models.allowed-origins:${JARVIS_MODEL_ALLOWED_ORIGINS:}}") String allowed,
                 @Value("${jarvis.knowledge.embedding.provider:ollama}") String provider,
                 @Value("${jarvis.knowledge.embedding.model:nomic-embed-text}") String defaultModel,
                 @Value("${jarvis.knowledge.embedding.base-url:http://127.0.0.1:11434}") String main,
                 @Value("${jarvis.knowledge.embedding.ollama-base-url:http://127.0.0.1:11434}") String ollama,
                 @Value("${jarvis.knowledge.embedding.openai-compatible-base-url:}") String openai) {
        this.pool = new RedisPermitPool(redis);
        this.workload = workload;
        this.credentials = credentials;
        this.client = new ModelClient(json);
        this.db = db;
        this.prefix = prefix + "{catalog}";
        this.ollamaUrl = provider.equalsIgnoreCase("ollama") ? main : ollama;
        this.defaultProvider = provider.toLowerCase(Locale.ROOT).replace('_','-');
        this.defaultModel = defaultModel;
        for (String value : (main+","+ollama+","+openai+","+allowed).split(",")) {
            if (!value.isBlank()) origins.add(origin(value.strip()));
        }
    }

    private String origin(String url) {
        try {
            URI uri = URI.create(url);
            if (!Set.of("http","https").contains(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                    || uri.getQuery()!=null || uri.getFragment()!=null || url.length()>1024 || uri.getPort()>65535
                    || !uri.normalize().equals(uri) || uri.getRawPath().contains("%")) throw new IllegalArgumentException();
            return uri.getScheme()+"://"+uri.getRawAuthority().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException | NullPointerException error) {
            throw INVALID.error("模型地址须为 HTTP 或 HTTPS 地址，不能携带身份信息或查询参数");
        }
    }

    String validate(String raw) {
        String url = Objects.toString(raw,"").strip().replaceFirst("/+$","");
        if (!origins.contains(origin(url))) throw INVALID.error("服务地址未列入部署配置 JARVIS_MODEL_ALLOWED_ORIGINS");
        return url;
    }

    <T> T invoke(KnowledgeModelEntity model, String operation, long units, boolean interactive, Function<Endpoint,T> work) {
        if (!model.isEnabled()) throw UNAVAILABLE.error("所选模型已停用，请联系管理员");
        long started = System.nanoTime();
        boolean success = false;
        try {
            T result = workload.model(interactive, () -> {
                if (model.getId()==null) return work.apply(null);
                try (var permit = pool.acquire(prefix,-1,prefix+":"+model.getId(),model.getConcurrency())) {
                    if (permit==null) throw CAPACITY.error("所选模型的并发名额已用完，请稍后重试");
                    String endpoint = validate(model.getEndpoint());
                    String token = credentials.reveal(model.getId(),endpoint,model.getSecret());
                    return work.apply(new Endpoint(model.getProvider(),model.getName(),endpoint,token,model.getTimeoutSeconds()));
                }
            });
            success = true;
            return result;
        } catch (ApiException error) {
            throw error;
        } catch (DataAccessException failure) {
            throw UNAVAILABLE.error("模型并发控制暂不可用");
        } catch (RuntimeException failure) {
            if ("EMBEDDING".equals(model.getKind()) && !"健康检测".equals(operation)) throw failure;
            throw UNAVAILABLE.error("模型服务调用失败，请核对模型能力、连接及超时配置");
        } finally {
            var amount = success ? model.getUnitPrice().multiply(BigDecimal.valueOf(units,3)) : BigDecimal.ZERO;
            try {
                db.update("""
                        INSERT INTO knowledge_model_call(model_id,kind,provider,name,operation,elapsed_ms,units,amount,success)
                        VALUES (?,?,?,?,?,?,?,?,?)
                        """, model.getId(),model.getKind(),model.getProvider(),model.getName(),operation,
                        (System.nanoTime()-started)/1_000_000,units,amount,success);
            } catch (DataAccessException ignored) {
                log.warn("无法写入模型调用记录，模型标识 {}",model.getId());
            }
        }
    }

    @Scheduled(cron="0 20 3 * * *",zone="UTC")
    void expire() {
        db.update("DELETE FROM knowledge_model_call WHERE created_at<now()-interval '90 days'");
    }

    @PreDestroy
    void close() {
        pool.close();
        client.close();
    }
}
