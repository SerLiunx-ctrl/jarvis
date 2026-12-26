package com.serliunx.langchain.knowledge.source;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource.Type;
import com.serliunx.langchain.knowledge.source.SourceConnections.Profile;
import com.serliunx.langchain.knowledge.source.SourceConnections.Target;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证来源白名单、远端地址、凭据范围、归档读取和 S3 签名请求。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class SourceReaderTest {
    private final UUID owner = UUID.randomUUID();

    @Test
    void sourcesAreClosedByDefaultAndSocketResolverBlocksLocalhost() {
        var config = new SourceConnections(new SourceConnections.Properties(null, null));
        assertThat(config.options(owner).allowedHosts()).isEmpty();
        assertThat(config.options(owner).connections()).isEmpty();
        assertThatThrownBy(() -> config.resolve(owner, Type.WEB, "https://docs.example.org/", null))
                .isInstanceOf(ApiException.class).hasMessageContaining("未开放公开数据源");
        assertThatThrownBy(() -> config.resolve(owner, Type.S3, "https://s3.example.org/bucket", null))
                .isInstanceOf(ApiException.class).hasMessageContaining("服务端配置的连接别名");
        assertThatThrownBy(() -> new SourceHttp().fetch(URI.create("https://localhost/"), "GET", Map.of(), 128))
                .isInstanceOf(UnknownHostException.class);
    }

    @Test
    void rejectsInternalAddressesUnsafeUrlsAndForeignAliases() throws Exception {
        for (String ip : List.of("127.0.0.1", "0.0.0.0", "169.254.169.254", "10.1.2.3", "172.16.3.4",
                "192.168.42.4", "100.64.1.2", "::1", "fc00::1", "fe80::1", "::ffff:127.0.0.1", "64:ff9b::a00:1")) {
            assertThat(SourceHttp.isPublic(InetAddress.getByName(ip))).as(ip).isFalse();
        }
        assertThat(SourceHttp.isPublic(InetAddress.getByName("8.8.8.8"))).isTrue();
        var profile = new Profile(owner, Type.WEB, "https://private.example.org/guide", null, null, "secret",
                null, null, null, null);
        var config = new SourceConnections(new SourceConnections.Properties(List.of("docs.example.org"), Map.of("alias", profile)));
        assertThat(config.options(owner).connections()).hasSize(1);
        assertThat(config.options(UUID.randomUUID()).connections()).isEmpty();
        assertThatThrownBy(() -> config.resolve(UUID.randomUUID(), Type.WEB, "", "alias")).isInstanceOf(ApiException.class);
        for (String url : List.of("http://docs.example.org/", "https://bad.example.org/",
                "https://docs.example.org@bad.example.org", "https://name:secret@docs.example.org",
                "https://docs.example.org/a/%2e%2E/b", "https://docs.example.org?key=secret",
                "https://docs.example.org:4443", "https://docs.example.org./", "file:///test")) {
            assertThatThrownBy(() -> config.resolve(owner, Type.WEB, url, null))
                    .isInstanceOf(ApiException.class).hasMessageNotContaining("secret");
        }
    }

    @Test
    void gitReadsOnlySupportedFilesAndUsesRepositoryPaths() throws IOException {
        var target = new Target(URI.create("https://repo.example.org/main.zip"), null);
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer)) {
            for (String path : List.of("project-main/docs/example.md", "project-main/.hidden.txt",
                    "project-main/LICENSE", "project-main/src/binary.class")) {
                zip.putNextEntry(new ZipEntry(path));
                zip.write("内容".getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        var reader = new SourceReader(new SourceHttp() {
            @Override
            Response fetch(URI uri, String method, Map<String, String> headers, int limit) {
                assertThat(uri).isEqualTo(target.url());
                assertThat(method).isEqualTo("GET");
                return new Response(buffer.toByteArray(), "application/zip");
            }
        }, DataSize.ofMegabytes(1));
        var result = reader.read(Type.GIT, target);
        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.path()).isEqualTo("docs/example.md");
            assertThat(item.fileName()).isEqualTo("example.md");
        });
    }

    @Test
    void webDavRestrictsResponsesToTheConfiguredDirectory() throws IOException {
        var target = new Target(URI.create("https://dav.example.org/files/"), null);
        String template = """
                <d:multistatus xmlns:d="DAV:"><d:response><d:href>%s</d:href></d:response></d:multistatus>
                """;
        var listings = new ArrayDeque<>(List.of(
                response(template.formatted("/files/report.txt")),
                response(template.formatted("https://bad.example.org/files/report.txt")),
                response(template.formatted("/files/%2e%2e/other/report.txt")),
                response("<!DOCTYPE test SYSTEM 'file:///test'><test/>")));
        var reader = new SourceReader(new SourceHttp() {
            @Override
            Response fetch(URI uri, String method, Map<String, String> headers, int limit) {
                if ("PROPFIND".equals(method)) {
                    assertThat(uri).isEqualTo(target.url());
                    return listings.remove();
                }
                assertThat(uri.toString()).isEqualTo("https://dav.example.org/files/report.txt");
                return response("report");
            }
        }, DataSize.ofMegabytes(1));
        assertThat(reader.read(Type.WEBDAV, target)).extracting(SourceReader.Item::fileName).containsExactly("report.txt");
        for (int index = 0; index < 3; index++) {
            assertThatThrownBy(() -> reader.read(Type.WEBDAV, target)).isInstanceOf(SourceFailure.class);
        }
    }

    @Test
    void s3SignsOnlyTheConfiguredPrefixAndPreservesUnicodeKeys() throws IOException {
        var profile = new Profile(owner, Type.S3, "https://s3.example.org/bucket", null, null, null,
                "test-key", "test-secret", "us-east-1", "docs/");
        var target = new Target(URI.create(profile.url()), profile);
        var reader = new SourceReader(new SourceHttp() {
            @Override
            Response fetch(URI uri, String method, Map<String, String> headers, int limit) {
                assertThat(headers.get("Authorization")).startsWith("AWS4-HMAC-SHA256").doesNotContain("test-secret");
                assertThat(headers.keySet()).anyMatch(key -> key.equalsIgnoreCase("x-amz-content-sha256"));
                if (uri.getQuery() != null) {
                    assertThat(uri.getQuery()).contains("list-type=2", "prefix=docs/");
                    return response("""
                            <ListBucketResult><Contents><Key>docs/产品 报告.md</Key></Contents>
                            <Contents><Key>private/passwords.txt</Key></Contents>
                            <IsTruncated>false</IsTruncated></ListBucketResult>
                            """);
                }
                assertThat(uri.getPath()).isEqualTo("/bucket/docs/产品 报告.md");
                return response("产品报告");
            }
        }, DataSize.ofMegabytes(1));
        assertThat(reader.read(Type.S3, target)).extracting(SourceReader.Item::fileName).containsExactly("产品 报告.md");
    }

    private static SourceHttp.Response response(String value) {
        return new SourceHttp.Response(value.getBytes(UTF_8), "application/xml");
    }
}
