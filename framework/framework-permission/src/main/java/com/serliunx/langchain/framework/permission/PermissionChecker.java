package com.serliunx.langchain.framework.permission;

import java.util.UUID;

/**
 * 由业务模块实现账号权限判定，供控制器及后台任务复用。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@FunctionalInterface
public interface PermissionChecker {

    /** 校验指定账号能否执行目标操作。账号停用或权限不足时抛出业务异常。 */
    void require(UUID accountId, String permission);
}
