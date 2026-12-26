package com.serliunx.langchain.framework.s3;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 按需装配连接 AWS S3 或 S3 兼容服务的同步客户端。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@AutoConfiguration
@ConditionalOnClass({S3Client.class, UrlConnectionHttpClient.class})
@ConditionalOnProperty(prefix = "jarvis.s3", name = "enabled", havingValue = "true")
@ConditionalOnMissingBean(S3Client.class)
@EnableConfigurationProperties(S3Properties.class)
public class S3FrameworkAutoConfiguration {

    @Bean(destroyMethod = "close")
    S3Client s3Client(S3Properties properties) {
        boolean customEndpoint = properties.endpoint() != null;
        boolean pathStyleAccess = properties.pathStyleAccess() == null
                ? customEndpoint : properties.pathStyleAccess();
        var builder = S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .region(Region.of(properties.region()))
                .forcePathStyle(pathStyleAccess);

        if (customEndpoint) {
            // 兼容服务端可能未实现 AWS S3 的可选校验字段，继续使用协议要求的校验。
            builder.endpointOverride(properties.endpoint())
                    .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                    .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        }
        if (properties.accessKey() != null) {
            builder.credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())));
        }
        return builder.build();
    }
}
