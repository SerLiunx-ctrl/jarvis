package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 仅向配置允许的公网地址投递签名事件。使用已检查的 IP 建连，并按原域名校验 TLS 证书。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
final class ApplicationWebhookSender {

    private final List<String> hosts;
    private final String localUrl;
    private final String masterKey;

    ApplicationWebhookSender(@Value("${jarvis.webhook.hosts:}") String hosts,
                             @Value("${jarvis.webhook.local-url:}") String localUrl,
                             @Value("${jarvis.webhook.secret:}") String masterKey) {
        this.hosts = Arrays.stream(hosts.split(",")).map(String::strip)
                .map(host -> host.toLowerCase(Locale.ROOT)).filter(host -> !host.isBlank()).toList();
        this.localUrl = localUrl;
        this.masterKey = masterKey;
    }

    boolean enabled() {
        return masterKey.length() >= 32 && (!hosts.isEmpty() || !localUrl.isBlank());
    }

    URI validate(String url) {
        if (!enabled()) {
            throw new KnowledgeApiException(HttpStatus.SERVICE_UNAVAILABLE, ApplicationApiCode.WEBHOOK_UNAVAILABLE,
                    "管理员尚未配置回调主机与签名主密钥");
        }
        if (url == null || url.length() > 2048) {
            throw invalidUrl();
        }
        URI parsed;
        try {
            parsed = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw invalidUrl();
        }
        if (parsed.getHost() == null || parsed.getRawUserInfo() != null || parsed.getRawFragment() != null
                || !url.equals(parsed.toASCIIString()) || parsed.getRawQuery() != null
                || parsed.getRawPath().startsWith("//")) {
            throw invalidUrl();
        }
        if (url.equals(localUrl) && "http".equals(parsed.getScheme()) && "127.0.0.1".equals(parsed.getHost())
                && parsed.getPort() > 0 && parsed.getPort() <= 65535) {
            return parsed;
        }
        String host = parsed.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equals(parsed.getScheme()) || parsed.getPort() != -1 && parsed.getPort() != 443
                || !hosts.contains(host) || !host.matches("[a-z0-9.-]+\\.[a-z]{2,63}")) {
            throw invalidUrl();
        }
        return parsed;
    }

    // 只允许 IPv4 全球单播及 IPv6 全球单播段，拒绝映射、过渡、文档及保留地址。
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] ip = address.getAddress();
        int a = ip[0] & 255;
        int b = ip[1] & 255;
        int c = ip[2] & 255;
        if (ip.length == 16) {
            return (a & 0xe0) == 0x20 && !(a == 0x20 && (b == 2 || b == 1 && (c < 2 || c == 0x0d)))
                    && !(a == 0x3f && (b & 0xf0) == 0xf0);
        }
        return a > 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 192 && (b == 0 || b == 88 && c == 99))
                && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                && !(a == 203 && b == 0 && c == 113);
    }

    String secret(UUID subscriptionId) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                hmac(masterKey, ("jarvis-webhook-v1:" + subscriptionId).getBytes(UTF_8)));
    }

    // 连接只解析一次，禁用代理、跳转和连接复用，防止目标被重定向到其他主机。
    boolean send(String url, UUID subscriptionId, byte[] body) throws IOException {
        URI target = validate(url);
        boolean local = "http".equals(target.getScheme());
        var addresses = InetAddress.getAllByName(target.getHost());
        if (!local && !Arrays.stream(addresses).allMatch(ApplicationWebhookSender::isPublic)) {
            throw new IOException("回调地址未通过公网地址检查");
        }
        try (var socket = new Socket(Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress(addresses[0], local ? target.getPort() : 443), 3000);
            socket.setSoTimeout(4000);
            if (local) {
                return post(socket, target, subscriptionId, body);
            }
            var factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (var secure = (SSLSocket) factory.createSocket(socket, target.getHost(), 443, true)) {
                var parameters = secure.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                secure.setSSLParameters(parameters);
                secure.startHandshake();
                return post(secure, target, subscriptionId, body);
            }
        }
    }

    private boolean post(Socket socket, URI url, UUID subscriptionId, byte[] body) throws IOException {
        String time = Long.toString(Instant.now().getEpochSecond());
        String signature = HexFormat.of().formatHex(hmac(secret(subscriptionId), (time + ".").getBytes(US_ASCII), body));
        String path = url.getRawPath().isEmpty() ? "/" : url.getRawPath();
        String headers = "POST " + path + " HTTP/1.1\r\nHost: " + url.getRawAuthority()
                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\nX-Jarvis-Timestamp: " + time + "\r\nX-Jarvis-Signature: sha256=" + signature
                + "\r\nConnection: close\r\n\r\n";
        var output = socket.getOutputStream();
        output.write(headers.getBytes(US_ASCII));
        output.write(body);
        output.flush();
        // 只读固定长度的协议和状态码，不下载回调响应内容。
        String status = new String(socket.getInputStream().readNBytes(13), US_ASCII);
        return status.matches("HTTP/1\\.[01] 2[0-9]{2} ");
    }

    private static byte[] hmac(String key, byte[]... parts) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(UTF_8), "HmacSHA256"));
            for (var part : parts) {
                mac.update(part);
            }
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法签署回调事件", e);
        }
    }

    private static KnowledgeApiException invalidUrl() {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, ApplicationApiCode.INVALID_APPLICATION,
                "请使用允许的 HTTPS 回调主机和路径，不附加查询参数或凭据");
    }
}
