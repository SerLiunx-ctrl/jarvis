package com.serliunx.langchain.framework.permission;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.UUID;

/**
 * 绑定本次操作的账号与权限校验器，显式传递调用身份，避免线程复用导致身份串用。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public record PermissionContext(UUID accountId, PermissionChecker checker) {

    /** 创建已认证账号的权限上下文，禁止传入空账号或校验器。 */
    public PermissionContext {
        Objects.requireNonNull(accountId, "权限校验必须指定账号");
        Objects.requireNonNull(checker, "权限校验器不能为空");
    }

    /** 逐项校验业务操作所需权限，任一项缺失即终止。 */
    public void require(String... permissions) {
        for (String permission : permissions) {
            checker.require(accountId, permission);
        }
    }

    /** 同时检查类与方法上的权限声明，未声明时返回 false，由调用方拒绝访问。 */
    public boolean checkHandler(Class<?> type, Method method) {
        var controller = type.getAnnotation(RequirePermission.class);
        var action = method.getAnnotation(RequirePermission.class);
        if (controller != null) {
            require(controller.value());
        }
        if (action != null) {
            require(action.value());
        }
        return controller != null || action != null;
    }
}
