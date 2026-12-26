package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.knowledge.dto.Administration.*;
import com.serliunx.langchain.knowledge.entity.AccountEntity;
import com.serliunx.langchain.knowledge.mapper.AccountMapper;
import com.serliunx.langchain.knowledge.service.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.*;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 管理账号角色、个人例外及额度模板，串行保护最后一名管理员并审计变更。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class AdministrationServiceImpl implements AdministrationService {
    private static final Set<String> QUOTAS = Set.of(
            "libraries", "storageBytes", "fileBytes", "files",
            "chunks", "searchConcurrency", "indexConcurrency", "pendingTasks",
            "dailySearches", "dailyOcrPages", "applications", "openPerMinute",
            "openDaily", "sources");
    private static final String ACCOUNTS = """
            SELECT (to_jsonb(d) || jsonb_build_object('usage',jsonb_build_object('storageBytes',
                coalesce((SELECT used FROM sys_quota_usage WHERE account_id=d."accountId" AND quota_key='storageBytes'),0))))::text
            FROM sys_account_detail d
            """;
    private final JdbcTemplate db;
    private final AccountMapper accounts;
    private final ObjectMapper json;
    private final AccessPolicyService policy;
    private final ResourceUsageService resources;
    private final AccountSessionService sessions;
    private final WorkloadService workload;

    private void check(UUID actor) {
        policy.require(actor, "system:admin");
    }

    private void lock(UUID actor) {
        // 授权变更串行提交，排队中的管理员也必须重新检查身份。
        db.queryForObject("SELECT singleton FROM sys_admin_state FOR UPDATE", Boolean.class);
        check(actor);
    }

    private <T> RowMapper<T> decode(Class<T> type) {
        return (row, index) -> json.readValue(row.getString(1), type);
    }

    private <T> PageResult<T> page(PageQuery p, String from, String select, String order,
                                   RowMapper<T> mapper, Object... args) {
        long total = db.queryForObject("SELECT count(*) " + from, Long.class, args);
        var values = new ArrayList<>(Arrays.asList(args));
        values.add(p.size());
        values.add((long) (p.page() - 1) * p.size());
        var result = db.query(select + " " + order + " LIMIT ? OFFSET ?", mapper, values.toArray());
        return new PageResult<>(result, p.page(), p.size(), total);
    }

    private static String term(String input) {
        return input == null ? "" : input.strip();
    }

    /** 查看个人权限及用量。 */
    @Override
    public Detail personal(UUID actor) {
        Detail d = snapshot(actor);
        Map<String, Long> usage = new HashMap<>(resources.usage(actor));
        usage.putAll(workload.usage(actor));
        return new Detail(d.accountId(), d.username(), d.enabled(), d.createdAt(), d.lastLoginAt(), d.policyVersion(),
                d.admin(), d.roleIds(), d.roles(), d.templateId(), d.templateName(), d.allow(), d.deny(),
                d.permissions(), d.overrides(), d.limits(), usage);
    }

    private Detail snapshot(UUID id) {
        return db.query(ACCOUNTS + " WHERE d.\"accountId\"=?", decode(Detail.class), id).stream()
                .findFirst().orElseThrow(() -> MISSING.error("账号不存在"));
    }

    /** 筛选账号。 */
    @Override
    public PageResult<Detail> accounts(UUID actor, PageQuery page, String name, Boolean enabled, UUID roleId, UUID templateId) {
        check(actor);
        String filter = """
                 WHERE strpos(lower(d.username),lower(?))>0 AND (?::boolean IS NULL OR d.enabled=?)
                 AND (?::uuid IS NULL OR ?=ANY(d."roleIds")) AND (?::uuid IS NULL OR d."templateId"=?)
                """;
        return page(page, "FROM sys_account_detail d " + filter, ACCOUNTS + filter,
                "ORDER BY d.\"createdAt\" DESC,d.\"accountId\"", decode(Detail.class), term(name), enabled, enabled,
                roleId, roleId, templateId, templateId);
    }

    /** 查看账号权限和用量。 */
    @Override
    public Detail detail(UUID actor, UUID accountId) {
        check(actor);
        return personal(accountId);
    }

    /** 保存账号权限与额度。 */
    @Override
    @Transactional
    public void assign(UUID actor, Assignment body) {
        lock(actor);
        if (body.accountId() == null || body.enabled() == null || body.policyVersion() == null
                || body.roleIds() == null || body.roleIds().isEmpty() || body.templateId() == null) {
            throw INVALID.error("请指定账号、状态、策略版本、角色和额度模板");
        }
        UUID id = body.accountId();
        Detail before = snapshot(id);
        if (before.policyVersion() != body.policyVersion()) throw CONFLICT.error("策略已更新，请刷新后重试");
        var roles = new LinkedHashSet<>(body.roleIds());
        var available = new HashMap<UUID, String>();
        db.query("SELECT id,code FROM sys_role", rs -> {
            available.put(rs.getObject(1, UUID.class), rs.getString(2));
        });
        if (!available.keySet().containsAll(roles)) throw INVALID.error("角色不存在");
        if (roles.size() > 1 && roles.stream().map(available::get).anyMatch("GUEST"::equals)) {
            throw INVALID.error("访客不能同时拥有其他角色");
        }
        var allow = validatePermissions(body.allow());
        var deny = validatePermissions(body.deny());
        if (!Collections.disjoint(allow, deny)) throw INVALID.error("不能同时授予并拒绝同一权限");
        if (!allow.isEmpty() && roles.stream().map(available::get).anyMatch("GUEST"::equals)) {
            throw INVALID.error("变更访客角色后才可单独授予权限");
        }
        var overrides = validateLimits(body.overrides(), false);
        if (db.update("""
                UPDATE sys_account_quota SET template_id=?, overrides=?::jsonb
                WHERE account_id=? AND EXISTS(SELECT FROM sys_quota_template WHERE id=?)
                """, body.templateId(), json.writeValueAsString(overrides), id, body.templateId()) != 1) {
            throw INVALID.error("额度模板不存在");
        }
        db.update("DELETE FROM sys_account_role WHERE account_id=?", id);
        for (UUID role : roles) db.update("INSERT INTO sys_account_role VALUES (?,?)", id, role);
        db.update("DELETE FROM sys_account_permission WHERE account_id=?", id);
        for (String key : allow) db.update("INSERT INTO sys_account_permission VALUES (?,?,true)", id, key);
        for (String key : deny) db.update("INSERT INTO sys_account_permission VALUES (?,?,false)", id, key);
        accounts.update(Wrappers.<AccountEntity>lambdaUpdate().eq(AccountEntity::getId, id)
                .set(AccountEntity::getEnabled, body.enabled()).set(AccountEntity::getPolicyVersion, before.policyVersion()+1));
        if (!Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT FROM sys_effective_permission WHERE permission='system:admin')", Boolean.class))) {
            throw CONFLICT.error("必须保留至少一名已启用的超级管理员");
        }
        if (before.enabled() && !body.enabled()) sessions.revokeAll(id);
        policy.audit(actor, "更新账号授权", id.toString(), summary(before) + " → " + summary(snapshot(id)));
    }

    private String summary(Detail d) {
        return d.username() + (d.enabled() ? " 启用 " : " 停用 ") + d.roles() + "，模板 " + d.templateName()
                + "，授予 " + d.allow() + "，拒绝 " + d.deny() + "，自定义额度 " + d.overrides();
    }

    private Set<String> validatePermissions(List<String> list) {
        if (list == null) throw INVALID.error("请提供权限清单");
        var unique = new TreeSet<String>();
        if (list.stream().anyMatch(Objects::isNull) || !db.queryForList(
                "SELECT code FROM sys_permission", String.class).containsAll(list)) throw INVALID.error("包含无效或保留权限");
        unique.addAll(list);
        return unique;
    }

    private Map<String, Long> validateLimits(Map<String, Long> values, boolean complete) {
        if (values == null || !QUOTAS.containsAll(values.keySet()) || (complete && values.size() != QUOTAS.size())
                || values.values().stream().anyMatch(v -> v == null || v < -1 || v > 9_007_199_254_740_991L)) {
            throw INVALID.error("请检查额度名称及数值，负一表示不限，零表示禁止，模板必须包含所有额度");
        }
        return values;
    }

    /** 读取可分配权限目录。 */
    @Override
    public List<Permission> permissions(UUID actor) {
        check(actor);
        return db.query("SELECT code,name,group_name,description FROM sys_permission ORDER BY group_name,code",
                (rs, n) -> new Permission(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4)));
    }

    /** 查询角色。 */
    @Override
    public PageResult<Role> roles(UUID actor, PageQuery page, String name) {
        check(actor);
        return catalogPage(page, name, "sys_role_detail", Role.class);
    }

    private <T> PageResult<T> catalogPage(PageQuery page, String name, String view, Class<T> type) {
        String from = "FROM " + view + " d WHERE strpos(lower(d.name),lower(?))>0";
        return page(page, from, "SELECT to_jsonb(d)::text " + from, "ORDER BY d.system DESC,d.name,d.id",
                decode(type), term(name));
    }

    /** 创建角色。 */
    @Override
    @Transactional
    public Role createRole(UUID actor, RoleInput body) {
        lock(actor);
        return saveRole(actor, null, body);
    }

    /** 修改角色。 */
    @Override
    @Transactional
    public Role updateRole(UUID actor, RoleInput body) {
        lock(actor);
        if (body.id() == null) throw INVALID.error("缺少角色标识");
        return saveRole(actor, body.id(), body);
    }

    private Role saveRole(UUID actor, UUID id, RoleInput body) {
        var permissions = validatePermissions(body.permissions());
        UUID key = saveCatalog("sys_role", id, body.name(), body.description());
        var old = db.queryForList("SELECT permission FROM sys_role_permission WHERE role_id=?", String.class, key);
        db.update("DELETE FROM sys_role_permission WHERE role_id=?", key);
        for (String permission : permissions) db.update("INSERT INTO sys_role_permission VALUES (?,?)", key, permission);
        db.update("UPDATE account SET policy_version=policy_version+1 WHERE id IN (SELECT account_id FROM sys_account_role WHERE role_id=?)", key);
        policy.audit(actor, id == null ? "创建角色" : "更新角色", key.toString(), body.name() + " " + old + " → " + permissions);
        return db.queryForObject("SELECT to_jsonb(d)::text FROM sys_role_detail d WHERE id=?", decode(Role.class), key);
    }

    /** 删除未使用的自定义角色。 */
    @Override
    @Transactional
    public void deleteRole(UUID actor, UUID roleId) {
        lock(actor);
        remove(actor, roleId, true);
    }

    /** 查询额度模板。 */
    @Override
    public PageResult<Template> templates(UUID actor, PageQuery page, String name) {
        check(actor);
        return catalogPage(page, name, "sys_template_detail", Template.class);
    }

    /** 创建额度模板。 */
    @Override
    @Transactional
    public Template createTemplate(UUID actor, TemplateInput body) {
        lock(actor);
        return saveTemplate(actor, null, body);
    }

    /** 修改额度模板。 */
    @Override
    @Transactional
    public Template updateTemplate(UUID actor, TemplateInput body) {
        lock(actor);
        if (body.id() == null) throw INVALID.error("缺少模板标识");
        return saveTemplate(actor, body.id(), body);
    }

    private Template saveTemplate(UUID actor, UUID id, TemplateInput body) {
        var limits = validateLimits(body.limits(), true);
        UUID key = saveCatalog("sys_quota_template", id, body.name(), body.description());
        var old = db.queryForObject("SELECT limits::text FROM sys_template_detail WHERE id=?", String.class, key);
        db.update("DELETE FROM sys_quota_template_item WHERE template_id=?", key);
        limits.forEach((k,v) -> db.update("INSERT INTO sys_quota_template_item VALUES (?,?,?)", key, k, v));
        db.update("UPDATE account SET policy_version=policy_version+1 WHERE id IN (SELECT account_id FROM sys_account_quota WHERE template_id=?)", key);
        policy.audit(actor, id == null ? "创建额度模板" : "更新额度模板", key.toString(),
                body.name() + " " + (old == null ? "" : old) + " → " + limits);
        return db.queryForObject("SELECT to_jsonb(d)::text FROM sys_template_detail d WHERE id=?", decode(Template.class), key);
    }

    /** 删除未使用的自定义额度模板。 */
    @Override
    @Transactional
    public void deleteTemplate(UUID actor, UUID templateId) {
        lock(actor);
        remove(actor, templateId, false);
    }

    // 表名只来自本类固定常量，外部输入均由 JDBC 绑定。
    private UUID saveCatalog(String table, UUID id, String name, String description) {
        String label = term(name);
        String note = term(description);
        if (label.isBlank() || label.length() > 64 || note.length() > 500) throw INVALID.error("名称须为 1 至 64 字，说明最多 500 字");
        UUID key = id == null ? UUID.randomUUID() : id;
        if (db.queryForObject("SELECT count(*) FROM " + table + " WHERE name=? AND id<>?", Long.class, label, key)>0) {
            throw CONFLICT.error("名称已被使用");
        }
        if (id == null) {
            db.update("INSERT INTO " + table + "(id,name,description) VALUES (?,?,?)", key,label,note);
        } else if (db.update("UPDATE " + table + " SET name=?,description=? WHERE id=? "
                + "AND coalesce(code,'') NOT IN ('SUPER_ADMIN','GUEST','LEGACY')", label,note,key)!=1) {
            throw CONFLICT.error("目标不存在或已被系统锁定");
        }
        return key;
    }

    private void remove(UUID actor, UUID key, boolean role) {
        String table = role ? "sys_role" : "sys_quota_template";
        String usage = role ? "sys_account_role WHERE role_id=?" : "sys_account_quota WHERE template_id=?";
        var names = db.queryForList("DELETE FROM " + table + " WHERE id=? AND code IS NULL "
                + "AND NOT EXISTS(SELECT FROM " + usage + ") RETURNING name", String.class, key, key);
        if (names.isEmpty()) throw CONFLICT.error("只能删除未使用的自定义角色或模板");
        policy.audit(actor, role ? "删除角色" : "删除额度模板", key.toString(), names.getFirst());
    }

    /** 筛选操作日志。 */
    @Override
    public PageResult<Log> logs(UUID actor, PageQuery page, String operator, String action, String target) {
        check(actor);
        String from = "FROM sys_operation_log WHERE strpos(lower(operator),lower(?))>0 AND strpos(action,?)>0 AND strpos(target,?)>0";
        return page(page, from, "SELECT id,operator,action,target,detail,created_at " + from, "ORDER BY created_at DESC,id",
                (rs,n) -> new Log(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getString(5),rs.getObject(6,OffsetDateTime.class)),term(operator),term(action),term(target));
    }

    /** 查看集群资源用量。 */
    @Override
    public Monitor monitor(UUID actor) {
        check(actor);
        return workload.monitor();
    }

    /** 校准资源用量。 */
    @Override
    @Transactional
    public void reconcile(UUID actor) {
        lock(actor);
        resources.reconcile();
        policy.audit(actor, "校准资源用量", "系统", "按当前资源记录核对用量");
    }
}
