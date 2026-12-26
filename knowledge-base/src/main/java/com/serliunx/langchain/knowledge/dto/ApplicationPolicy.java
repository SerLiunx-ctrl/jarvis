package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 定义应用的建库开关、调用额度、密钥有效期和逐库权限。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description = "完整授权设置，替换原配置并与旧 knowledgeBaseIds 字段互斥")
public record ApplicationPolicy(
        @Schema(description = "允许应用创建新库，默认关闭，新库授权受账号已开通的接口限制") Boolean allowCreate,
        @Schema(description = "每个 UTC 自然分钟最多调用次数，0 不限", minimum = "0") Integer requestsPerMinute,
        @Schema(description = "每个 UTC 自然日最多调用次数，0 不限", minimum = "0") Integer dailyQuota,
        @Schema(description = "密钥失效时间，带时区的 ISO 8601 字符串，空为不限，轮换后保留此期限") OffsetDateTime keyExpiresAt,
        @Schema(description = "逐库授权列表，空数组解除所有绑定", requiredMode = Schema.RequiredMode.REQUIRED)
        List<Grant> grants) {

    /** 省略建库开关时关闭，未设置的调用上限为零。 */
    public ApplicationPolicy {
        allowCreate = Boolean.TRUE.equals(allowCreate);
        requestsPerMinute = requestsPerMinute == null ? 0 : requestsPerMinute;
        dailyQuota = dailyQuota == null ? 0 : dailyQuota;
    }

    @Schema(description = "授予单个知识库的能力，空列表仅保留绑定，所有操作均受账号权限上限限制")
    public record Grant(@Schema(description = "当前账号所属知识库标识") UUID knowledgeBaseId,
                        @Schema(description = "检索、查看文档与原文、上传、删除文档、管理知识库及索引")
                        Set<Permission> permissions) {
    }

    /** 使用固定标志位持久化，便于在同一 SQL 中限定资源和操作。 */
    public enum Permission {
        SEARCH(1), READ_DOCUMENTS(2), UPLOAD(4), DELETE_DOCUMENTS(8), MANAGE(16);

        public static final int ALL = 31;
        private final int mask;

        Permission(int mask) {
            this.mask = mask;
        }

        /** 返回此权限的数据库标志位。 */
        public int mask() {
            return mask;
        }
    }
}
