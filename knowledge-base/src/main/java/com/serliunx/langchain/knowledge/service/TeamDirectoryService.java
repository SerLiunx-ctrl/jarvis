package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;

/**
 * 定义组织与成员的授权及业务操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface TeamDirectoryService {
    /** 查询我的组织。 */
    PageResult<Team> teams(UUID actor, String name, PageQuery query);

    /** 创建组织。 */
    UUID createTeam(UUID actor, TeamInput input);

    /** 重命名组织。 */
    void renameTeam(UUID actor, TeamInput input);

    /** 解散组织并收回组织授权。 */
    void deleteTeam(UUID actor, UUID teamId);

    /** 查询组织部门与用户组。 */
    PageResult<Unit> units(UUID actor, UUID teamId, PageQuery query);

    /** 创建部门或用户组。 */
    UUID createUnit(UUID actor, UnitInput input);

    /** 重命名部门或用户组。 */
    void renameUnit(UUID actor, UnitInput input);

    /** 删除部门或用户组并收回关联授权。 */
    void deleteUnit(UUID actor, UUID teamId, UUID unitId);

    /** 筛选组织或分组成员。 */
    PageResult<Member> members(UUID actor, UUID teamId, UUID unitId, String name, PageQuery query);

    /** 按完整用户名加入组织部门或用户组。 */
    void join(UUID actor, Join input);

    /** 从组织或分组移除成员。 */
    void leave(UUID actor, UUID teamId, UUID accountId, UUID unitId);
}
