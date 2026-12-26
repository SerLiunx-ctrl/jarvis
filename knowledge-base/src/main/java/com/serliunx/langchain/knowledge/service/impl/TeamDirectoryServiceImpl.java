package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.service.TeamDirectoryService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.serliunx.langchain.knowledge.service.CollaborationCode.*;
import static com.serliunx.langchain.knowledge.service.impl.CollaborationQueries.*;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.knowledge.entity.CollaborationTeamEntity;
import com.serliunx.langchain.knowledge.entity.CollaborationUnitEntity;
import com.serliunx.langchain.knowledge.mapper.CollaborationTeamMapper;
import com.serliunx.langchain.knowledge.mapper.CollaborationUnitMapper;
import org.springframework.dao.DuplicateKeyException;
import java.util.Set;

/**
 * 校验组织归属并管理成员、部门和用户组。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
class TeamDirectoryServiceImpl implements TeamDirectoryService {
    private final JdbcTemplate db;
    private final CollaborationQueries scopes;
    private final CollaborationTeamMapper teams;
    private final CollaborationUnitMapper units;
    private final AccessPolicyService policy;

    private void manage(UUID actor, UUID teamId) {
        if (teams.selectOne(Wrappers.<CollaborationTeamEntity>lambdaQuery()
                .eq(CollaborationTeamEntity::getId,teamId)
                .eq(CollaborationTeamEntity::getOwnerAccountId,actor)
                .last("FOR UPDATE")) == null) throw MISSING.error("找不到可管理的组织");
    }

    private void member(UUID actor, UUID team) {
        if (!Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT FROM collaboration_member WHERE team_id=? AND account_id=?)",
                Boolean.class,team,actor))) throw MISSING.error("找不到所属组织");
    }

    private CollaborationUnitEntity unit(UUID teamId, UUID id) {
        var found = units.selectOne(Wrappers.<CollaborationUnitEntity>lambdaQuery()
                .eq(CollaborationUnitEntity::getId,id).eq(CollaborationUnitEntity::getTeamId,teamId));
        if (found == null) throw MISSING.error("该组织没有此部门或用户组");
        return found;
    }

    /** 查询我的组织。 */
    @Override
    public PageResult<Team> teams(UUID actor, String name, PageQuery query) {
        return scopes.page(Team.class,query,"""
                t.id,t.name,o.username AS owner,t.owner_account_id=m.account_id AS managed,t.created_at,
                (SELECT count(*) FROM collaboration_member WHERE team_id=t.id) AS members
                ""","""
                FROM collaboration_team t JOIN collaboration_member m ON t.id=m.team_id
                JOIN account o ON o.id=t.owner_account_id
                WHERE m.account_id=? AND strpos(lower(t.name),lower(?))>0
                ""","t.created_at DESC,t.id",actor,term(name));
    }

    /** 创建组织。 */
    @Override
    @Transactional
    public UUID createTeam(UUID actor, TeamInput input) {
        var team = new CollaborationTeamEntity();
        team.setOwnerAccountId(actor);
        team.setName(title(input.name()));
        try {
            teams.insert(team);
        } catch (DuplicateKeyException duplicate) {
            throw CONFLICT.error("已创建同名组织");
        }
        db.update("INSERT INTO collaboration_member(team_id,account_id) VALUES (?,?)",team.getId(),actor);
        policy.audit(actor,"创建组织",team.getId().toString(),team.getName());
        return team.getId();
    }

    /** 重命名组织。 */
    @Override
    @Transactional
    public void renameTeam(UUID actor, TeamInput input) {
        manage(actor,input.teamId());
        try {
            changed(teams.update(Wrappers.<CollaborationTeamEntity>lambdaUpdate()
                    .eq(CollaborationTeamEntity::getId,input.teamId()).eq(CollaborationTeamEntity::getOwnerAccountId,actor)
                    .set(CollaborationTeamEntity::getName,title(input.name()))));
        } catch (DuplicateKeyException duplicate) {
            throw CONFLICT.error("已创建同名组织");
        }
        policy.audit(actor,"重命名组织",input.teamId().toString(),title(input.name()));
    }

    /** 解散组织并收回组织授权。 */
    @Override
    @Transactional
    public void deleteTeam(UUID actor, UUID teamId) {
        manage(actor,teamId);
        changed(teams.delete(Wrappers.<CollaborationTeamEntity>lambdaQuery()
                .eq(CollaborationTeamEntity::getId,teamId).eq(CollaborationTeamEntity::getOwnerAccountId,actor)));
        policy.audit(actor,"解散组织",teamId.toString(),"同步清除分组及关联授权");
    }

    /** 查询组织部门与用户组。 */
    @Override
    public PageResult<Unit> units(UUID actor, UUID teamId, PageQuery query) {
        member(actor,teamId);
        return scopes.page(Unit.class,query,"""
                u.id,u.team_id,u.kind,u.name,(SELECT count(*) FROM collaboration_membership WHERE unit_id=u.id) AS members
                ""","FROM collaboration_unit u WHERE u.team_id=?","u.kind,u.name,u.id",teamId);
    }

    /** 创建部门或用户组。 */
    @Override
    @Transactional
    public UUID createUnit(UUID actor, UnitInput input) {
        manage(actor,input.teamId());
        if (input.kind()==null || !Set.of("DEPARTMENT","GROUP").contains(input.kind())) throw INVALID.error("分组类型无效");
        var unit = new CollaborationUnitEntity();
        unit.setTeamId(input.teamId());
        unit.setKind(input.kind());
        unit.setName(title(input.name()));
        try {
            units.insert(unit);
        } catch (DuplicateKeyException duplicate) {
            throw CONFLICT.error("同类型分组名称已存在");
        }
        policy.audit(actor,"创建组织分组",unit.getId().toString(),unit.getName());
        return unit.getId();
    }

    /** 重命名部门或用户组。 */
    @Override
    @Transactional
    public void renameUnit(UUID actor, UnitInput input) {
        manage(actor,input.teamId());
        var unit = unit(input.teamId(),input.unitId());
        unit.setName(title(input.name()));
        try {
            changed(units.updateById(unit));
        } catch (DuplicateKeyException duplicate) {
            throw CONFLICT.error("同类型分组名称已存在");
        }
        policy.audit(actor,"重命名组织分组",unit.getId().toString(),unit.getName());
    }

    /** 删除部门或用户组并收回关联授权。 */
    @Override
    @Transactional
    public void deleteUnit(UUID actor, UUID teamId, UUID unitId) {
        manage(actor,teamId);
        changed(units.delete(Wrappers.<CollaborationUnitEntity>lambdaQuery()
                .eq(CollaborationUnitEntity::getTeamId,teamId).eq(CollaborationUnitEntity::getId,unitId)));
        policy.audit(actor,"删除组织分组",unitId.toString(),"同步清除分组授权");
    }

    /** 筛选组织或分组成员。 */
    @Override
    public PageResult<Member> members(UUID actor, UUID teamId, UUID unitId, String name, PageQuery query) {
        member(actor,teamId);
        return scopes.page(Member.class,query,"""
                m.account_id,a.username,m.joined_at,
                (SELECT u.name FROM collaboration_membership s JOIN collaboration_unit u ON u.id=s.unit_id
                  WHERE s.account_id=a.id AND s.team_id=m.team_id AND u.kind='DEPARTMENT') AS department,
                (SELECT string_agg(u.name,'、' ORDER BY u.name) FROM collaboration_membership s
                  JOIN collaboration_unit u ON u.id=s.unit_id
                  WHERE s.account_id=a.id AND s.team_id=m.team_id AND u.kind='GROUP') AS groups
                ""","""
                FROM collaboration_member m JOIN account a ON a.id=m.account_id
                WHERE m.team_id=? AND strpos(lower(a.username),lower(?))>0
                AND (?::uuid IS NULL OR EXISTS(SELECT FROM collaboration_membership s
                WHERE s.account_id=a.id AND s.team_id=m.team_id AND s.unit_id=?))
                ""","m.joined_at,m.account_id",teamId,term(name),unitId,unitId);
    }

    /** 按完整用户名加入组织部门或用户组。 */
    @Override
    @Transactional
    public void join(UUID actor, Join input) {
        manage(actor,input.teamId());
        UUID id = scopes.user(input.username());
        db.update("INSERT INTO collaboration_member(team_id,account_id) VALUES (?,?) ON CONFLICT DO NOTHING",
                input.teamId(),id);
        if (input.unitId()!=null) {
            var group = unit(input.teamId(),input.unitId());
            if (group.getKind().equals("DEPARTMENT")) {
                db.update("""
                        DELETE FROM collaboration_membership s USING collaboration_unit u
                        WHERE s.unit_id=u.id AND s.account_id=? AND u.team_id=? AND u.kind='DEPARTMENT'
                        """,id,input.teamId());
            }
            db.update("INSERT INTO collaboration_membership(team_id,unit_id,account_id) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                    input.teamId(),input.unitId(),id);
        }
        policy.audit(actor,"添加成员",id.toString(),"组织 " + input.teamId() + (input.unitId()==null ? "" : " 分组 " + input.unitId()));
    }

    /** 从组织或分组移除成员。 */
    @Override
    @Transactional
    public void leave(UUID actor, UUID teamId, UUID accountId, UUID unitId) {
        if (!actor.equals(accountId)) manage(actor,teamId);
        if (unitId==null) {
            if (Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS(SELECT FROM collaboration_team WHERE id=? AND owner_account_id=?)
                    """,Boolean.class,teamId,accountId))) throw DENIED.error("组织创建者不能退出，请先解散组织");
            changed(db.update("DELETE FROM collaboration_member WHERE team_id=? AND account_id=?",teamId,accountId));
        } else {
            changed(db.update("DELETE FROM collaboration_membership WHERE team_id=? AND account_id=? AND unit_id=?",
                    teamId,accountId,unitId));
        }
        policy.audit(actor,"移除成员",accountId.toString(),"组织 " + teamId + (unitId==null ? "" : " 分组 " + unitId));
    }
}
