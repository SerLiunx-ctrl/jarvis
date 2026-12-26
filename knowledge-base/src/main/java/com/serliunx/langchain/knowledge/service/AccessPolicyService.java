package com.serliunx.langchain.knowledge.service;

import java.util.Set;
import java.util.UUID;

/**
 * 读取账号的生效权限与额度，记录敏感操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface AccessPolicyService {
    /** 检查账号是否存在且可用。 */
    boolean enabled(UUID accountId);

    /** 检查指定权限是否生效。 */
    boolean allowed(UUID accountId, String permission);

    /** 校验权限，不满足时返回业务异常。 */
    void require(UUID accountId, String permission);

    /** 返回合并角色及账号例外后的权限。 */
    Set<String> permissions(UUID accountId);

    /** 写入不包含凭证的操作记录。 */
    void audit(UUID operator, String action, String target, String detail);

    /** 获取账号有效上限，负一表示不限。 */
    long limit(UUID accountId, String key);
}
