package com.serliunx.langchain.knowledge.config;

import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 按部署者显式指定的已有账号标识一次性初始化超级管理员。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@RequiredArgsConstructor
public class AdministratorBootstrap implements ApplicationRunner {
    private final JdbcTemplate db;
    private final AccessPolicyService policy;

    @Value("${jarvis.admin.bootstrap-account-id:}")
    private String account;

    /** 仅首次配置时执行，避免重启恢复已被撤销的管理员身份。 */
    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        if (account.isBlank() || Boolean.TRUE.equals(db.queryForObject(
                "SELECT initialized_at IS NOT NULL FROM sys_admin_state FOR UPDATE", Boolean.class))) return;
        UUID id = UUID.fromString(account.strip());
        if (!policy.enabled(id)) throw new IllegalStateException("指定的管理员账号不存在或已停用");
        db.update("DELETE FROM sys_account_role WHERE account_id=?", id);
        db.update("INSERT INTO sys_account_role SELECT ?,id FROM sys_role WHERE code='SUPER_ADMIN'", id);
        db.update("""
                UPDATE sys_account_quota SET template_id=(SELECT id FROM sys_quota_template WHERE code='LEGACY')
                WHERE account_id=?
                """, id);
        db.update("UPDATE account SET policy_version=policy_version+1 WHERE id=?", id);
        db.update("UPDATE sys_admin_state SET initialized_at=now()");
        policy.audit(null, "初始化超级管理员", id.toString(), "按部署配置设置首位管理员");
    }
}
