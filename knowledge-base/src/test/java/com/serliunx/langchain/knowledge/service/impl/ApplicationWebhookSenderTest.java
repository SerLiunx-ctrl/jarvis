package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证回调目的地址、测试地址和签名密钥隔离，不执行外部网络请求。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class ApplicationWebhookSenderTest {

    private final String secret = UUID.randomUUID().toString();

    @Test
    void rejectsUnsafeOrUnconfiguredDestinations() {
        var sender = new ApplicationWebhookSender("hooks.example.org", "", secret);
        assertThat(sender.validate("https://hooks.example.org/callback")).isEqualTo(URI.create("https://hooks.example.org/callback"));
        for (var url : List.of("http://hooks.example.org/callback", "https://hooks.example.org:8443/",
                "https://user@hooks.example.org/", "https://hooks.example.org.evil.test/",
                "https://127.0.0.1/", "http://127.0.0.1:8999/test", "https://hooks.example.org/?secret=value",
                "https://hooks.example.org//other", "https://hooks.example.org/#fragment")) {
            assertThatThrownBy(() -> sender.validate(url)).isInstanceOf(KnowledgeApiException.class);
        }
        assertThat(new ApplicationWebhookSender("", "", secret).enabled()).isFalse();
        assertThat(new ApplicationWebhookSender("hooks.example.org", "", "short").enabled()).isFalse();
    }

    @Test
    void permitsOnlyTheSingleConfiguredLocalTestEndpoint() {
        String url = "http://127.0.0.1:8999/webhook";
        var sender = new ApplicationWebhookSender("", url, secret);
        assertThat(sender.validate(url)).isEqualTo(URI.create(url));
        assertThatThrownBy(() -> sender.validate(url + "/next")).isInstanceOf(KnowledgeApiException.class);
        var subscription = UUID.randomUUID();
        assertThat(sender.secret(subscription)).isEqualTo(sender.secret(subscription)).isNotEqualTo(sender.secret(UUID.randomUUID()));
    }

    @Test
    void rejectsNonPublicAddressesEvenWhenDnsReturnsAnAllowedName() throws Exception {
        for (var ip : List.of("127.0.0.1", "10.1.2.3", "172.17.0.1", "192.168.1.1", "169.254.169.254",
                "0.0.0.0", "100.100.100.200", "192.0.2.1", "198.18.0.2", "224.0.0.1", "240.0.0.1",
                "::1", "::ffff:127.0.0.1", "fd00::1", "fe80::2", "2001:db8::1", "2002:7f00:1::1")) {
            assertThat(ApplicationWebhookSender.isPublic(InetAddress.getByName(ip))).as(ip).isFalse();
        }
        assertThat(ApplicationWebhookSender.isPublic(InetAddress.getByName("8.8.8.8"))).isTrue();
        assertThat(ApplicationWebhookSender.isPublic(InetAddress.getByName("2606:4700:4700::1111"))).isTrue();
    }
}
