package com.serliunx.langchain.knowledge.source;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 限制同步出站连接的解析地址、时长和读取量，保持原主机名进行 TLS 校验。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
class SourceHttp {

    private static final String PROPERTIES = """
            <d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>
            """;

    Response fetch(URI uri, String method, Map<String, String> headers, int limit) throws IOException {
        var connection = ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(5))
                .setSocketTimeout(Timeout.ofSeconds(12)).build();
        var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(new PublicAddresses(uri.getHost())).setDefaultConnectionConfig(connection).build();
        try (var http = HttpClients.custom().setConnectionManager(manager).disableRedirectHandling()
                .disableAutomaticRetries().disableCookieManagement().disableContentCompression().build()) {
            var request = new HttpUriRequestBase(method, uri);
            headers.forEach(request::setHeader);
            if ("PROPFIND".equals(method)) {
                request.setHeader("Depth", "1");
                request.setEntity(new StringEntity(PROPERTIES, ContentType.APPLICATION_XML));
            }
            var timeout = CompletableFuture.runAsync(request::cancel, CompletableFuture.delayedExecutor(25, TimeUnit.SECONDS));
            try {
                return http.execute(request, response -> {
                    if (response.getCode() >= 300 && response.getCode() < 400) {
                        throw new SourceFailure("数据源不允许重定向，请使用最终 HTTPS 地址");
                    }
                    var entity = response.getEntity();
                    if ((response.getCode() != 200 && response.getCode() != 207) || entity == null) {
                        throw new SourceFailure("数据源返回 HTTP " + response.getCode() + "，请检查地址和读取权限");
                    }
                    if (entity.getContentLength() > limit) {
                        throw new SourceFailure("数据源响应超过大小上限");
                    }
                    var bytes = entity.getContent().readNBytes(limit + 1);
                    if (bytes.length > limit) {
                        request.cancel();
                        throw new SourceFailure("数据源响应超过大小上限");
                    }
                    return new Response(bytes, entity.getContentType());
                });
            } finally {
                timeout.cancel(false);
            }
        }
    }

    record Response(byte[] bytes, String contentType) {
    }

    // 在建立 TCP 连接的解析器内直接过滤，返回经过检查的地址，避免校验后再次通过 DNS 解析。
    private record PublicAddresses(String allowedHost) implements DnsResolver {
        /** 仅允许目标主机解析到可公开路由的地址。 */
        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            if (!allowedHost.equalsIgnoreCase(host)) {
                throw new UnknownHostException();
            }
            InetAddress[] addresses = InetAddress.getAllByName(host);
            for (var address : addresses) {
                if (!isPublic(address)) {
                    throw new UnknownHostException();
                }
            }
            return addresses;
        }

        /** 保留经过白名单校验的原域名。 */
        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }

    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] ip = address.getAddress();
        int a = Byte.toUnsignedInt(ip[0]);
        int b = Byte.toUnsignedInt(ip[1]);
        int c = Byte.toUnsignedInt(ip[2]);
        if (address instanceof Inet4Address) {
            return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 192 && (b == 0 || b == 88 && c == 99))
                    && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                    && !(a == 203 && b == 0 && c == 113)
                    && !address.getHostAddress().equals("168.63.129.16");
        }
        // 仅允许 IPv6 全局单播，排除转换地址、协议专用地址和文档地址。
        return (a & 0xe0) == 0x20 && !(a == 0x20 && (b == 2 || b == 1 && (c <= 1 || c == 13 && ip[3] == (byte) 184)))
                && !(a == 0x3f && b == 0xff);
    }
}
