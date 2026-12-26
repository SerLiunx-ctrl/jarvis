package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.ApplicationPolicy;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy.Permission;
import com.serliunx.langchain.knowledge.service.AdministrationCode;

import java.util.Set;

/**
 * 将账号的开放接口白名单映射为可授予应用的能力上限。每次调用仍须校验具体接口及逐库授权。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
record ApplicationPermissionScope(boolean create, int mask) {

    static ApplicationPermissionScope from(Set<String> codes) {
        boolean tableQuery = codes.contains("open:table:query");
        int mask = 0;
        for (var permission : Permission.values()) {
            boolean allowed = switch (permission) {
                case SEARCH -> tableQuery || codes.contains("open:search") || codes.contains("open:search:batch");
                case READ_DOCUMENTS -> tableQuery || codes.contains("open:changes") || codes.contains("open:health")
                        || codes.contains("open:document:list") || codes.contains("open:document:detail")
                        || codes.contains("open:chunk:list") || codes.contains("open:chunk:context");
                case UPLOAD -> codes.contains("open:document:upload");
                case DELETE_DOCUMENTS -> codes.contains("open:document:delete");
                case MANAGE -> codes.contains("open:kb:update") || codes.contains("open:kb:delete")
                        || codes.contains("open:document:reindex");
            };
            if (allowed) {
                mask |= permission.mask();
            }
        }
        return new ApplicationPermissionScope(codes.contains("open:kb:create"), mask);
    }

    void check(ApplicationPolicy policy) {
        if (policy == null) {
            return;
        }
        if (policy.allowCreate() && !create) {
            throw AdministrationCode.DENIED.error("账号未开通应用建库接口");
        }
        for (var grant : policy.grants()) {
            if (grant.permissions().stream().anyMatch(permission -> (permission.mask() & mask) == 0)) {
                throw AdministrationCode.DENIED.error("应用授权超出账号已开通的开放接口范围");
            }
        }
    }
}
