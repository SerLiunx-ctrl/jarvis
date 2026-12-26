package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.AdministrationCode;
import com.serliunx.langchain.knowledge.service.AuthApiCode;
import com.serliunx.langchain.framework.common.web.ApiException;
import org.springframework.http.HttpStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.UUID;

/**
 * 从当前已提交策略解析账号权限，确保既有令牌也受策略变更约束。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class AccessPolicyServiceImpl implements AccessPolicyService {
    private final JdbcTemplate db;

    /** 检查当前账号是否可用。 */
    @Override
    public boolean enabled(UUID accountId) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT FROM account WHERE id=? AND enabled)",
                Boolean.class, accountId));
    }

    /** 使用角色并集与用户例外判断单项权限。 */
    @Override
    public boolean allowed(UUID accountId, String permission) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT FROM sys_effective_permission WHERE account_id=? AND permission=?)",
                Boolean.class, accountId, permission));
    }

    /** 禁止未授权的调用，包含停用账号。 */
    @Override
    public void require(UUID accountId, String permission) {
        if (allowed(accountId, permission)) return;
        if (db.queryForObject("SELECT count(*) FROM account WHERE id=?", Long.class, accountId) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, AuthApiCode.ACCOUNT_NOT_FOUND, "账号不存在");
        }
        throw AdministrationCode.DENIED.error("当前账号没有此操作权限");
    }

    /** 查询账号所有生效权限。 */
    @Override
    public Set<String> permissions(UUID accountId) {
        return Set.copyOf(db.queryForList("SELECT permission FROM sys_effective_permission WHERE account_id=?",
                String.class, accountId));
    }

    /** 记录操作人名称快照与不含密钥的操作信息。 */
    @Override
    public void audit(UUID operator, String action, String target, String detail) {
        db.update("""
                INSERT INTO sys_operation_log(operator_id,operator,action,target,detail)
                VALUES (?,coalesce((SELECT username FROM account WHERE id=?),'系统'),?,?,?)
                """, operator, operator, action, target, detail);
    }

    /** 查询模板和账号例外合并后的额度。 */
    @Override
    public long limit(UUID accountId, String key) {
        return db.queryForObject("SELECT sys_quota_limit(?,?)", Long.class, accountId, key);
    }
}
