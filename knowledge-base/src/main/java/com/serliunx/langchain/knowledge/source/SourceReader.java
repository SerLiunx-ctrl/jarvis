package com.serliunx.langchain.knowledge.source;

import com.serliunx.langchain.knowledge.dto.KnowledgeSource.Type;
import com.serliunx.langchain.knowledge.source.SourceConnections.Profile;
import com.serliunx.langchain.knowledge.source.SourceConnections.Target;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

import static com.serliunx.langchain.knowledge.source.SourceConnections.blank;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 读取单页正文、Git 分支归档、指定桶前缀或 WebDAV 目录，限制总文件量和展开大小。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
class SourceReader {

    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private static final int LIST_BYTES = 2 * 1024 * 1024;
    private static final Set<String> EXTENSIONS = Set.of("md", "markdown", "txt", "pdf", "doc", "docx", "xls",
            "xlsx", "png", "jpg", "jpeg");
    private final SourceHttp http;
    private final int maxFileBytes;

    SourceReader(SourceHttp http, @Value("${spring.servlet.multipart.max-file-size:200MB}") DataSize maxSize) {
        this.http = http;
        maxFileBytes = maxSize.toBytes() < 0 ? MAX_BYTES : (int) Math.min(MAX_BYTES, maxSize.toBytes());
    }

    List<Item> read(Type type, Target target) throws IOException {
        var batch = new Batch();
        switch (type) {
            case WEB -> web(target, batch);
            case GIT -> git(target, batch);
            case WEBDAV -> webDav(target, batch);
            case S3 -> s3(target, batch);
        }
        if (batch.items.isEmpty()) {
            throw new SourceFailure("未发现可导入的非空文档，请检查远端内容和文件格式");
        }
        return batch.items;
    }

    private void web(Target target, Batch batch) throws IOException {
        URI url = target.url();
        var response = http.fetch(url, "GET", credentials(target.profile()), maxFileBytes);
        String mime = response.contentType() == null ? "" : response.contentType().toLowerCase(Locale.ROOT);
        if (!mime.contains("html") && supported(url.getPath())) {
            batch.add(url.getPath(), name(url.getPath()), response.bytes());
            return;
        }
        if (mime.startsWith("text/plain")) {
            batch.add("body", url.getHost() + ".txt", response.bytes());
            return;
        }
        if (!mime.contains("html")) {
            throw new SourceFailure("网页未返回 HTML 或受支持的文档类型");
        }
        // 仅解析本次响应字节，不跟随页面中的外链、图片、脚本或刷新指令。
        var document = Jsoup.parse(new ByteArrayInputStream(response.bytes()), null, url.toString());
        document.select("script,style,noscript,nav,aside,footer,form,button,iframe,object,svg,[hidden]").remove();
        var article = document.selectFirst("article,main,[role=main]");
        if (article == null) {
            article = document.body();
        }
        if (article.text().isBlank()) {
            throw new SourceFailure("网页没有可读取的静态正文");
        }
        String title = document.title().isBlank() ? url.getHost() : document.title();
        String fileName = title.replaceAll("[\\p{Cc}\\\\/:*?\"<>|]", "_");
        article.select("p,div,section,li,tr,pre,blockquote,h1,h2,h3,h4,h5,h6").forEach(block -> {
            block.before("\n\n");
            block.after("\n\n");
        });
        article.select("h1,h2,h3,h4,h5,h6").forEach(h -> h.prependText("#".repeat(h.tagName().charAt(1) - '0') + " "));
        String body = "# " + title + "\n\n" + article.wholeText().replaceAll("\\n{3,}", "\n\n").strip();
        batch.add("body", fileName.substring(0, Math.min(fileName.length(), 140)) + ".md", body.getBytes(UTF_8));
    }

    private void git(Target target, Batch batch) throws IOException {
        var response = http.fetch(target.url(), "GET", credentials(target.profile()), MAX_BYTES);
        int expanded = 0;
        int entries = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(response.bytes()))) {
            byte[] buffer = new byte[8192];
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++entries > 10_000) {
                    throw new SourceFailure("Git 归档条目过多，请缩小同步范围");
                }
                String path = entry.getName();
                if (path.startsWith("/") || path.startsWith("../") || path.contains("/../") || path.contains("\\")) {
                    throw new SourceFailure("Git 归档包含无效的文件路径");
                }
                // GitHub、GitLab 导出的外层目录常含提交号，文件身份仅取仓库内相对路径。
                int firstSlash = path.indexOf('/');
                if (firstSlash >= 0) {
                    path = path.substring(firstSlash + 1);
                }
                boolean keep = !entry.isDirectory() && supported(path) && !path.startsWith(".") && !path.contains("/.");
                var data = new ByteArrayOutputStream();
                for (int count; (count = zip.read(buffer)) >= 0; ) {
                    expanded += count;
                    if (expanded > 64 * 1024 * 1024 || keep && data.size() + count > maxFileBytes) {
                        throw new SourceFailure("Git 归档展开大小或单个文件超过限制");
                    }
                    if (keep) {
                        data.write(buffer, 0, count);
                    }
                }
                if (keep) {
                    batch.add(path, name(path), data.toByteArray());
                }
            }
        }
        if (entries == 0) {
            throw new SourceFailure("请使用 Git 仓库分支的 ZIP 归档直链");
        }
    }

    private void webDav(Target target, Batch batch) throws IOException {
        var headers = credentials(target.profile());
        var root = target.url();
        var directories = new ArrayDeque<URI>();
        var visited = new HashSet<String>();
        directories.add(root);
        visited.add(root.getPath());
        while (!directories.isEmpty()) {
            URI current = directories.remove();
            var list = xml(batch.fetch(current, "PROPFIND", headers, LIST_BYTES)).getElementsByTagNameNS("*", "response");
            for (int i = 0; i < list.getLength(); i++) {
                var item = (Element) list.item(i);
                var href = URI.create(text(item, "href"));
                var child = current.resolve(href);
                if (!root.getScheme().equalsIgnoreCase(child.getScheme())
                        || !root.getRawAuthority().equalsIgnoreCase(child.getRawAuthority())
                        || child.getRawQuery() != null || child.getRawFragment() != null
                        || !SourceConnections.cleanPath(child) || !child.getPath().startsWith(root.getPath())
                        || child.getPath().length() > 2048) {
                    throw new SourceFailure("WebDAV 返回了目录范围外的地址");
                }
                if (!visited.add(child.getPath())) {
                    continue;
                }
                if (visited.size() > 10_000) {
                    throw new SourceFailure("WebDAV 目录条目过多，请缩小同步范围");
                }
                if (item.getElementsByTagNameNS("*", "collection").getLength() > 0) {
                    directories.add(child.getPath().endsWith("/") ? child : URI.create(child.toASCIIString() + "/"));
                } else if (supported(child.getPath())) {
                    batch.add(child.getPath(), name(child.getPath()), batch.fetch(child, "GET", headers, maxFileBytes));
                }
            }
        }
    }

    private void s3(Target target, Batch batch) throws IOException {
        var profile = target.profile();
        String prefix = profile.prefix() == null ? "" : profile.prefix();
        String bucket = target.url().toASCIIString().replaceFirst("/$", "");
        String token = null;
        do {
            var listing = SdkHttpRequest.builder().method(SdkHttpMethod.GET).uri(URI.create(bucket))
                    .putRawQueryParameter("list-type", "2").putRawQueryParameter("prefix", prefix);
            if (token != null) {
                listing.putRawQueryParameter("continuation-token", token);
            }
            var result = xml(signedGet(profile, listing.build(), batch, LIST_BYTES));
            if (!"ListBucketResult".equals(result.getLocalName())) {
                throw new SourceFailure("S3 列表响应格式无效");
            }
            NodeList contents = result.getElementsByTagNameNS("*", "Contents");
            for (int i = 0; i < contents.getLength(); i++) {
                String key = text((Element) contents.item(i), "Key");
                if (!key.startsWith(prefix) || !supported(key)) {
                    continue;
                }
                String encoded = URLEncoder.encode(key, UTF_8).replace("+", "%20").replace("%2F", "/")
                        .replace("*", "%2A").replace("%7E", "~");
                URI url = URI.create(bucket + "/" + encoded);
                if (!SourceConnections.cleanPath(url)) {
                    throw new SourceFailure("S3 对象路径无效");
                }
                var object = SdkHttpRequest.builder().method(SdkHttpMethod.GET).uri(url).build();
                batch.add(key, name(key), signedGet(profile, object, batch, maxFileBytes));
            }
            token = "true".equals(text(result, "IsTruncated")) ? text(result, "NextContinuationToken") : null;
        } while (token != null);
    }

    private byte[] signedGet(Profile profile, SdkHttpRequest request, Batch batch, int limit) throws IOException {
        var identity = AwsBasicCredentials.create(profile.accessKey(), profile.secretKey());
        var signed = AwsV4HttpSigner.create().sign(builder -> builder.identity(identity).request(request)
                .putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, "s3")
                .putProperty(AwsV4HttpSigner.REGION_NAME, profile.region())
                .putProperty(AwsV4HttpSigner.DOUBLE_URL_ENCODE, false)
                .putProperty(AwsV4HttpSigner.NORMALIZE_PATH, false));
        var headers = new LinkedHashMap<String, String>();
        signed.request().headers().forEach((key, values) -> headers.put(key, String.join(",", values)));
        return batch.fetch(signed.request().getUri(), "GET", headers, limit);
    }

    private static Map<String, String> credentials(Profile profile) {
        if (profile != null && !blank(profile.bearerToken())) {
            return Map.of("Authorization", "Bearer " + profile.bearerToken());
        }
        if (profile != null && !blank(profile.username()) && !blank(profile.password())) {
            var token = Base64.getEncoder().encodeToString((profile.username() + ":" + profile.password()).getBytes(UTF_8));
            return Map.of("Authorization", "Basic " + token);
        }
        return Map.of();
    }

    private static Element xml(byte[] bytes) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(new ByteArrayInputStream(bytes)).getDocumentElement();
        } catch (SAXException | ParserConfigurationException exception) {
            throw new SourceFailure("数据源目录格式无效");
        }
    }

    private static String text(Element item, String name) {
        var value = item.getElementsByTagNameNS("*", name).item(0);
        if (value == null) {
            throw new SourceFailure("数据源目录缺少必要字段");
        }
        return value.getTextContent();
    }

    private static boolean supported(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 && EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static String name(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    record Item(String path, String fileName, byte[] bytes) {
    }

    private final class Batch {
        private final List<Item> items = new ArrayList<>();
        private final Set<String> paths = new HashSet<>();
        private final long started = System.nanoTime();
        private int requests;
        private int size;

        private byte[] fetch(URI uri, String method, Map<String, String> headers, int limit) throws IOException {
            if (++requests > 130 || System.nanoTime() - started > TimeUnit.MINUTES.toNanos(3)) {
                throw new SourceFailure("数据源请求次数或同步时长超过限制，请缩小同步范围");
            }
            return http.fetch(uri, method, headers, limit).bytes();
        }

        private void add(String path, String fileName, byte[] bytes) {
            if (bytes.length == 0) {
                return;
            }
            if (path.length() > 2048 || path.contains("\\") || path.startsWith("../") || path.contains("/../")
                    || path.chars().anyMatch(Character::isISOControl) || !paths.add(path)) {
                throw new SourceFailure("数据源包含无效路径或重复文件");
            }
            size += bytes.length;
            if (items.size() >= 100 || size > MAX_BYTES || bytes.length > maxFileBytes) {
                throw new SourceFailure("同步批次超过 100 个文件、32 MB 或单文件上传限制");
            }
            items.add(new Item(path, fileName, bytes));
        }
    }
}
