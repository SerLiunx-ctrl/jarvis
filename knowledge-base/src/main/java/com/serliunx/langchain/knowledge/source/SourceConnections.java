package com.serliunx.langchain.knowledge.source;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource.Type;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 将公开主机白名单和按账号配置的只读凭据别名解析为固定 HTTPS 目标。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@EnableConfigurationProperties(SourceConnections.Properties.class)
public class SourceConnections {
    private final List<String> hosts;
    private final Map<String, Profile> profiles;

    SourceConnections(Properties config) {
        hosts = config.allowedHosts() == null ? List.of()
                : config.allowedHosts().stream().filter(s -> !s.isBlank()).map(s -> s.toLowerCase(Locale.ROOT)).toList();
        profiles = config.connections() == null ? Map.of() : config.connections();
    }

    /** 列出账号可以使用的连接类型和别名，不公开连接凭据。 */
    public KnowledgeSource.Options options(UUID owner) {
        return new KnowledgeSource.Options(hosts, profiles.entrySet().stream()
                .filter(item -> owner.equals(item.getValue().ownerAccountId()))
                .map(item -> new KnowledgeSource.Connection(item.getKey(), item.getValue().sourceType())).toList());
    }

    /** 提交数据源前校验主机白名单和服务端连接归属。 */
    public void validate(UUID owner, Type type, String location, String alias) {
        resolve(owner, type, location, alias);
    }

    Target resolve(UUID owner, Type type, String location, String alias) {
        if (type == null || location.isBlank() == (alias == null)) {
            throw invalid("请选择数据源类型，并提供公开地址或服务端连接别名");
        }
        Profile profile = null;
        if (alias != null) {
            profile = profiles.get(alias);
            if (profile == null || profile.sourceType() != type || !owner.equals(profile.ownerAccountId())) {
                throw invalid("数据源连接未配置或不可用");
            }
            location = profile.url();
        } else if (type == Type.S3) {
            throw invalid("S3 须使用服务端配置的连接别名");
        } else if (hosts.isEmpty()) {
            throw invalid("服务端未开放公开数据源，请先配置主机白名单或使用只读连接");
        }
        URI url;
        try {
            url = URI.create(location == null ? "" : location);
        } catch (IllegalArgumentException exception) {
            throw invalid("HTTPS 地址格式有误");
        }
        var host = url.getHost();
        if (!"https".equalsIgnoreCase(url.getScheme()) || host == null || !host.matches("[a-zA-Z0-9.-]+")
                || host.matches("[0-9.]+") || host.endsWith(".") || url.getUserInfo() != null
                || url.getRawQuery() != null || url.getRawFragment() != null || url.toASCIIString().length() > 1400
                || !cleanPath(url) || profile == null && url.getPort() != -1 && url.getPort() != 443) {
            throw invalid("仅支持 HTTPS 域名地址，不能包含凭据、查询参数、片段或相对路径");
        }
        if (profile == null && !hosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw invalid("此域名未加入服务端的数据源白名单");
        }
        if (type == Type.WEBDAV && !url.getPath().endsWith("/")) {
            throw invalid("WebDAV 目录地址请以 / 结尾");
        }
        if (type == Type.S3 && (!url.getPath().matches("/[a-zA-Z0-9.-]+/?")
                || blank(profile.accessKey()) || blank(profile.secretKey()) || blank(profile.region()))) {
            throw invalid("请在服务端配置 S3 桶地址、区域及只读密钥");
        }
        return new Target(url, profile);
    }

    static boolean cleanPath(URI uri) {
        String path = uri.getPath();
        return path != null && !path.contains("\\") && !path.contains("%") && !path.contains("//")
                && !path.matches("(?s).*/\\.{1,2}(/.*)?")
                && !path.chars().anyMatch(Character::isISOControl)
                && !uri.getRawPath().toLowerCase(Locale.ROOT).contains("%2f");
    }

    static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    @ConfigurationProperties(prefix = "jarvis.knowledge.sources")
    record Properties(List<String> allowedHosts, Map<String, Profile> connections) {
    }

    record Profile(UUID ownerAccountId, Type sourceType, String url, String username, String password,
                   String bearerToken, String accessKey, String secretKey, String region, String prefix) {
        /** 避免配置诊断时包含凭据。 */
        @Override
        public String toString() {
            return "数据源连接配置";
        }
    }

    record Target(URI url, Profile profile) {
    }
}
