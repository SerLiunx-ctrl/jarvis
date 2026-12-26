package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.Administration.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;
import java.util.List;

/**
 * 定义权限、额度、审计和资源监控的管理操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface AdministrationService {
    /** 查看个人权限及用量。 */
    Detail personal(UUID actor);

    /** 筛选账号。 */
    PageResult<Detail> accounts(UUID actor, PageQuery page, String name, Boolean enabled, UUID roleId, UUID templateId);

    /** 查看账号权限和用量。 */
    Detail detail(UUID actor, UUID accountId);

    /** 保存账号权限与额度。 */
    void assign(UUID actor, Assignment body);

    /** 读取可分配权限目录。 */
    List<Permission> permissions(UUID actor);

    /** 查询角色。 */
    PageResult<Role> roles(UUID actor, PageQuery page, String name);

    /** 创建角色。 */
    Role createRole(UUID actor, RoleInput body);

    /** 修改角色。 */
    Role updateRole(UUID actor, RoleInput body);

    /** 删除未使用的自定义角色。 */
    void deleteRole(UUID actor, UUID roleId);

    /** 查询额度模板。 */
    PageResult<Template> templates(UUID actor, PageQuery page, String name);

    /** 创建额度模板。 */
    Template createTemplate(UUID actor, TemplateInput body);

    /** 修改额度模板。 */
    Template updateTemplate(UUID actor, TemplateInput body);

    /** 删除未使用的自定义额度模板。 */
    void deleteTemplate(UUID actor, UUID templateId);

    /** 筛选操作日志。 */
    PageResult<Log> logs(UUID actor, PageQuery page, String operator, String action, String target);

    /** 查看集群资源用量。 */
    Monitor monitor(UUID actor);

    /** 校准资源用量。 */
    void reconcile(UUID actor);
}
