package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 封装模型目录、知识库智能设置及计费统计，不返回真实密钥。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class ModelDirectory {
    private ModelDirectory() {}

    @Schema(description="模型配置")
    public record Input(@Schema(description="修改时提供模型标识") UUID id,
                        @Schema(description="CHAT、EMBEDDING、RERANK、VISION 或 OCR") String kind,
                        @Schema(description="ollama 或 openai-compatible") String provider,
                        @Schema(description="供应商模型名") String name,
                        @Schema(description="受信任的服务根地址，Ollama 留空使用部署设置") String endpoint,
                        @JsonProperty(access=JsonProperty.Access.WRITE_ONLY)
                        @Schema(description="密钥，留空保留，修改地址须重新输入或显式清除") String apiKey,
                        @Schema(description="清除已保存的密钥") Boolean clearKey,
                        @Schema(description="向量维度，向量模型必填") Integer dimensions,
                        @Schema(description="读取超时，1 至 180 秒") int timeoutSeconds,
                        @Schema(description="此模型的集群并发，1 至 256") int concurrency,
                        @Schema(description="每千输入字符的参考价格，单位元，图像每张折算一千字符") BigDecimal unitPrice,
                        @Schema(description="允许业务使用") boolean enabled) {
        /** 未指定清空标记时，更新操作保留密钥。 */
        public Input {
            clearKey = Boolean.TRUE.equals(clearKey);
        }

        /** 避免请求被诊断日志输出时包含凭证。 */
        @Override
        public String toString() {
            return kind + "/" + provider + "/" + name;
        }
    }

    @Schema(description="可选模型")
    public record Choice(@Schema(description="模型标识") UUID id, @Schema(description="能力类型") String kind,
                         @Schema(description="供应商") String provider, @Schema(description="模型名") String name,
                         @Schema(description="向量维度") Integer dimensions) {}

    @Schema(description="模型管理信息")
    public record Item(@Schema(description="模型信息") Choice model,
                       @Schema(description="调用地址") String endpoint, @Schema(description="是否配置了密钥") boolean hasKey,
                       @Schema(description="超时秒数") int timeoutSeconds, @Schema(description="模型并发") int concurrency,
                       @Schema(description="每千字符单价") BigDecimal unitPrice, @Schema(description="是否启用") boolean enabled,
                       @Schema(description="最近检测时间") OffsetDateTime lastCheck, @Schema(description="检测结果") Boolean healthy,
                       @Schema(description="近三十天调用次数") long calls, @Schema(description="近三十天估算费用") BigDecimal amount) {}

    @Schema(description="单库智能处理设置")
    public record Intelligence(@Schema(description="知识库标识") UUID knowledgeBaseId,
                               @Schema(description="改写或摘要模型") UUID chatModelId,
                               @Schema(description="重排模型") UUID rerankModelId,
                               @Schema(description="图片理解模型") UUID visionModelId,
                               @Schema(description="文字识别模型") UUID ocrModelId,
                               @Schema(description="是否改写、扩展、拆解问题") Boolean rewrite,
                               @Schema(description="是否按语义切片") Boolean semantic,
                               @Schema(description="相邻语句相似度低于该值时切分，0 到 1") Double semanticThreshold,
                               @Schema(description="父片容纳的相邻子片数，0 关闭，2 至 12 开启") Integer parentChildren,
                               @Schema(description="重建时复用兼容向量") Boolean incremental) {
        /** 对缺省字段应用旧库的兼容设置。 */
        public Intelligence {
            rewrite = Boolean.TRUE.equals(rewrite);
            semantic = Boolean.TRUE.equals(semantic);
            semanticThreshold = semanticThreshold == null ? 0.55 : semanticThreshold;
            parentChildren = parentChildren == null ? 0 : parentChildren;
            incremental = !Boolean.FALSE.equals(incremental);
        }

        /** 旧库默认不调用额外的模型服务。 */
        public static Intelligence defaults(UUID id) {
            return new Intelligence(id,null,null,null,null,false,false,0.55,0,true);
        }
    }

    @Schema(description="调用记录，不含请求正文或结果")
    public record Call(@Schema(description="记录标识") UUID id, @Schema(description="模型标识，默认连接可为空") UUID modelId,
                       @Schema(description="能力类型") String kind, @Schema(description="供应商") String provider,
                       @Schema(description="模型名") String name, @Schema(description="操作") String operation,
                       @Schema(description="耗时毫秒") long elapsedMs, @Schema(description="折算输入字符数") long units,
                       @Schema(description="估算费用，元") BigDecimal amount, @Schema(description="是否成功") boolean success,
                       @Schema(description="调用时间") OffsetDateTime createdAt) {}

    @Schema(description="模型连通性检查")
    public record Check(@Schema(description="模型标识") UUID modelId) {}

    @Schema(description="Ollama 发现")
    public record Discovery(@Schema(description="服务地址，不传则使用服务端配置的 Ollama 地址") String endpoint) {}
}
