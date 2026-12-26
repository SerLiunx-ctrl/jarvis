package com.serliunx.langchain.framework.s3;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;

/**
 * 定义 S3 客户端的服务地址、签名区域、访问凭据与寻址方式。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@ConfigurationProperties("jarvis.s3")
record S3Properties(URI endpoint, @DefaultValue("us-east-1") String region,
                    String accessKey, String secretKey, Boolean pathStyleAccess) {

    S3Properties {
        if (endpoint != null && endpoint.toString().isEmpty()) {
            endpoint = null;
        }
        if (endpoint != null && !isServiceUri(endpoint)) {
            throw new IllegalArgumentException("S3 服务地址须为不含凭据、查询参数和片段的 HTTP 或 HTTPS 地址");
        }
        if (region == null || region.isBlank()) {
            throw new IllegalArgumentException("S3 签名区域不能为空");
        }
        region = region.strip();

        boolean hasAccessKey = accessKey != null && !accessKey.isBlank();
        boolean hasSecretKey = secretKey != null && !secretKey.isBlank();
        if (hasAccessKey != hasSecretKey || endpoint != null && !hasAccessKey) {
            throw new IllegalArgumentException("S3 访问密钥和秘密密钥须成对配置，自定义服务地址必须提供显式凭据");
        }
        if (!hasAccessKey) {
            accessKey = null;
            secretKey = null;
        }
    }

    /**
     * 返回适合日志输出的配置摘要。
     *
     * @return 签名区域和自定义服务状态
     */
    @Override
    public String toString() {
        return "S3Properties[region=" + region + ", customEndpoint=" + (endpoint != null) + "]";
    }

    private static boolean isServiceUri(URI uri) {
        return uri.getHost() != null
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null;
    }
}
