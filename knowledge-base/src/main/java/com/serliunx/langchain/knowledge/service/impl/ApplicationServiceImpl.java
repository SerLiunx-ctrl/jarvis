package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationCreateRequest;
import com.serliunx.langchain.knowledge.dto.ApplicationCredentialsResponse;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy.Permission;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.ApplicationResponse;
import com.serliunx.langchain.knowledge.dto.ApplicationUpdateRequest;
import com.serliunx.langchain.knowledge.dto.PublicKnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.entity.ApplicationEntity;
import com.serliunx.langchain.knowledge.entity.ApplicationGrantEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeBaseEntity;
import com.serliunx.langchain.knowledge.mapper.ApplicationGrantMapper;
import com.serliunx.langchain.knowledge.mapper.ApplicationMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeBaseMapper;
import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 管理账号名下的应用、密钥生命周期及知识库授权。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Service
public class ApplicationServiceImpl implements ApplicationService {

    private static final int MAX_NAME_LENGTH = 100;
    private static final int KEY_BYTES = 32;
    private static final int GRANT_QUERY_BATCH_SIZE = 1000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final byte[] ABSENT_KEY_DIGEST = new byte[32];

    private final ApplicationMapper applicationMapper;
    private final ApplicationGrantMapper grantMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final AccessPolicyService access;
    private final ApplicationGuard guard;

    /**
     * 创建协调应用资料和知识库授权的服务。
     *
     * @param applicationMapper 应用数据访问组件
     * @param grantMapper 应用授权数据访问组件
     * @param knowledgeBaseMapper 知识库归属校验组件
     * @param access 所属账号的开放权限策略
     * @param guard 应用来源、密钥与文档范围校验
     */
    public ApplicationServiceImpl(ApplicationMapper applicationMapper, ApplicationGrantMapper grantMapper,
                                  KnowledgeBaseMapper knowledgeBaseMapper, AccessPolicyService access, ApplicationGuard guard) {
        this.guard = guard;
        this.access = access;
        this.applicationMapper = applicationMapper;
        this.grantMapper = grantMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
    }

    /**
     * 在同一事务内创建启用的应用并写入知识库授权。
     *
     * @param ownerAccountId 当前登录账号
     * @param request 应用名称及知识库列表
     * @return 应用资料和本次签发的明文密钥
     */
    @Override
    @Transactional
    public ApplicationCredentialsResponse create(UUID ownerAccountId, ApplicationCreateRequest request) {
        String name = normalizeName(request.name());
        var policy = request.policy();
        var grants = validatePolicy(policy, request.knowledgeBaseIds());
        var scope = ApplicationPermissionScope.from(access.permissions(ownerAccountId));
        scope.check(policy);
        List<UUID> knowledgeBaseIds = lockOwnedKnowledgeBases(ownerAccountId,
                policy == null ? request.knowledgeBaseIds() : List.copyOf(grants.keySet()));
        String appKey = generateKey();
        var app = new ApplicationEntity();
        app.setOwnerAccountId(ownerAccountId);
        app.setName(name);
        app.setEnabled(true);
        app.setAllowCreate(policy == null ? scope.create() : policy.allowCreate());
        if (policy != null) {
            app.setRequestsPerMinute(policy.requestsPerMinute());
            app.setDailyQuota(policy.dailyQuota());
            app.setKeyExpiresAt(policy.keyExpiresAt());
        }
        app.setAppKeyDigest(digest(appKey));
        applicationMapper.insert(app);
        if (app.getId() == null) {
            throw new IllegalStateException("数据库未返回新应用标识");
        }
        saveGrants(app.getId(), knowledgeBaseIds, grants, scope);
        ApplicationEntity created = requireOwnedApplication(ownerAccountId, app.getId(), false);
        return new ApplicationCredentialsResponse(toResponse(created, knowledgeBaseIds), appKey);
    }

    /**
     * 分页返回当前账号名下的应用及各应用绑定的知识库。
     *
     * @param ownerAccountId 当前登录账号
     * @param pagination 页码和每页条数
     * @return 当前页的应用资料及分页统计
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<ApplicationResponse> list(UUID ownerAccountId, PageQuery pagination) {
        var page = applicationMapper.selectPage(new Page<>(pagination.page(), pagination.size()),
                ownedBy(ownerAccountId).orderByDesc(ApplicationEntity::getCreatedAt, ApplicationEntity::getId));
        var grants = readGrants(page.getRecords().stream().map(ApplicationEntity::getId).toList());
        var records = page.getRecords().stream()
                .map(app -> toResponse(app, grants.getOrDefault(app.getId(), List.of())))
                .toList();
        return new PageResult<>(records, page.getCurrent(), page.getSize(), page.getTotal());
    }

    /**
     * 校验账号归属后返回单个应用的完整管理资料。
     *
     * @param ownerAccountId 当前登录账号
     * @param appId 应用标识
     * @return 应用资料
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApplicationResponse find(UUID ownerAccountId, UUID appId) {
        return toResponse(requireOwnedApplication(ownerAccountId, appId, false), readGrants(appId));
    }

    /**
     * 串行化同一应用的修改，并在事务内更新指定字段和授权关系。
     *
     * @param ownerAccountId 当前登录账号
     * @param request 应用标识和需要修改的字段
     * @return 更新后的应用资料
     */
    @Override
    @Transactional
    public ApplicationResponse update(UUID ownerAccountId, ApplicationUpdateRequest request) {
        UUID appId = requireAppId(request.appId());
        String name = request.name() == null ? null : normalizeName(request.name());
        Boolean enabled = request.enabled();
        var app = requireOwnedApplication(ownerAccountId, appId, true);
        var policy = request.policy();
        var grants = validatePolicy(policy, request.knowledgeBaseIds());
        var scope = ApplicationPermissionScope.from(access.permissions(ownerAccountId));
        scope.check(policy);
        var bindingIds = policy == null ? request.knowledgeBaseIds() : List.copyOf(grants.keySet());
        var knowledgeBaseIds = bindingIds == null ? readGrants(appId) : lockOwnedKnowledgeBases(ownerAccountId, bindingIds);
        if (policy != null) {
            applicationMapper.update(Wrappers.<ApplicationEntity>lambdaUpdate()
                    .eq(ApplicationEntity::getOwnerAccountId, ownerAccountId)
                    .eq(ApplicationEntity::getId, appId)
                    .set(ApplicationEntity::isAllowCreate, policy.allowCreate())
                    .set(ApplicationEntity::getRequestsPerMinute, policy.requestsPerMinute())
                    .set(ApplicationEntity::getDailyQuota, policy.dailyQuota())
                    .set(ApplicationEntity::getKeyExpiresAt, policy.keyExpiresAt()));
        } else if (bindingIds != null) {
            // 旧客户端替换绑定时，已绑定库不得自动提升为全权限。
            for (var row : grantRows(appId)) {
                grants.put(row.getKnowledgeBaseId(), row.getPermissions());
            }
        }

        if (name != null || enabled != null) {
            applicationMapper.update(Wrappers.<ApplicationEntity>lambdaUpdate()
                    .eq(ApplicationEntity::getOwnerAccountId, ownerAccountId)
                    .eq(ApplicationEntity::getId, appId)
                    .set(name != null, ApplicationEntity::getName, name)
                    .set(enabled != null, ApplicationEntity::isEnabled, enabled));
            if (name != null) {
                app.setName(name);
            }
            if (enabled != null) {
                app.setEnabled(enabled);
            }
        }
        if (bindingIds != null) {
            grantMapper.delete(Wrappers.<ApplicationGrantEntity>lambdaQuery()
                    .eq(ApplicationGrantEntity::getApplicationId, appId));
            saveGrants(appId, knowledgeBaseIds, grants, scope);
            guard.removeOrphans(appId);
        }
        return toResponse(app, knowledgeBaseIds);
    }

    /**
     * 为当前账号名下的应用生成新密钥并替换已保存的密钥摘要。
     *
     * @param ownerAccountId 当前登录账号
     * @param appId 应用标识
     * @return 应用资料及本次签发的明文密钥
     */
    @Override
    @Transactional
    public ApplicationCredentialsResponse rotateKey(UUID ownerAccountId, UUID appId) {
        var app = requireOwnedApplication(ownerAccountId, appId, true);
        String appKey = generateKey();
        applicationMapper.update(Wrappers.<ApplicationEntity>lambdaUpdate()
                .eq(ApplicationEntity::getOwnerAccountId, ownerAccountId)
                .eq(ApplicationEntity::getId, appId)
                .set(ApplicationEntity::getAppKeyDigest, digest(appKey)));
        return new ApplicationCredentialsResponse(toResponse(app, readGrants(appId)), appKey);
    }

    /**
     * 删除指定账号的应用并由数据库级联删除其授权。
     *
     * @param ownerAccountId 当前登录账号
     * @param appId 应用标识
     */
    @Override
    @Transactional
    public void delete(UUID ownerAccountId, UUID appId) {
        int deleted = applicationMapper.delete(ownedBy(ownerAccountId)
                .eq(ApplicationEntity::getId, requireAppId(appId)));
        if (deleted == 0) {
            throw applicationNotFound();
        }
    }

    /**
     * 对启用的应用验证密钥摘要并返回应用和所属账号。
     *
     * @param appId 应用标识
     * @param appKey 应用密钥
     * @param remoteAddress 当前连接的来源 IP
     * @return 认证通过的应用身份
     * @throws KnowledgeApiException 凭据缺失、无效或应用停用时抛出
     */
    @Override
    public ApplicationPrincipal authenticate(UUID appId, String appKey, String remoteAddress) {
        if (appId == null || appKey == null || appKey.length() != 43 || !KEY_PATTERN.matcher(appKey).matches()) {
            throw invalidCredentials();
        }
        var app = applicationMapper.selectOne(Wrappers.<ApplicationEntity>lambdaQuery()
                .select(ApplicationEntity::getOwnerAccountId, ApplicationEntity::isEnabled,
                        ApplicationEntity::getAppKeyDigest, ApplicationEntity::getKeyExpiresAt,
                        ApplicationEntity::getRequestsPerMinute, ApplicationEntity::getDailyQuota)
                .eq(ApplicationEntity::getId, appId));
        byte[] expected = app == null ? ABSENT_KEY_DIGEST : app.getAppKeyDigest();
        byte[] presented = digest(appKey);
        boolean primary = MessageDigest.isEqual(expected, presented);
        if (app == null || !app.isEnabled() || !access.enabled(app.getOwnerAccountId())
                || app.getKeyExpiresAt() != null && !app.getKeyExpiresAt().isAfter(java.time.OffsetDateTime.now())) {
            throw invalidCredentials();
        }
        var invocation = new ApplicationPrincipal.Invocation();
        invocation.setKeyId(guard.check(appId, primary, presented, remoteAddress));
        return new ApplicationPrincipal(appId, app.getOwnerAccountId(), app.getRequestsPerMinute(),
                app.getDailyQuota(), invocation);
    }

    /**
     * 按当前应用的授权和启用状态分页返回可访问知识库。
     *
     * @param principal 应用认证身份
     * @param pagination 页码和每页条数
     * @return 该应用可访问的知识库及分页统计
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<PublicKnowledgeBaseResponse> listAccessibleKnowledgeBases(ApplicationPrincipal principal,
                                                                            PageQuery pagination) {
        var page = applicationMapper.selectAccessibleKnowledgeBases(new Page<>(pagination.page(), pagination.size()),
                principal.appId(), principal.ownerAccountId());
        return new PageResult<>(page.getRecords(), page.getCurrent(), page.getSize(), page.getTotal());
    }

    /**
     * 在数据库中校验知识库归属、启用状态和应用访问授权。
     *
     * @param principal 应用认证身份
     * @param knowledgeBaseId 待访问的知识库标识
     * @throws KnowledgeApiException 目标知识库不可由该应用访问时抛出
     */
    @Override
    public void requireKnowledgeBase(ApplicationPrincipal principal, UUID knowledgeBaseId, Permission permission) {
        if (knowledgeBaseId != null) {
            principal.invocation().getKnowledgeBaseIds().add(knowledgeBaseId);
        }
        if (knowledgeBaseId == null || !applicationMapper.canAccessKnowledgeBase(principal.appId(),
                principal.ownerAccountId(), knowledgeBaseId, permission == null ? 0 : permission.mask())) {
            throw knowledgeBaseNotFound();
        }
    }

    /** 在一致快照中返回当前账号所属应用的完整策略。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApplicationPolicy policy(UUID ownerAccountId, UUID appId) {
        var app = requireOwnedApplication(ownerAccountId, appId, false);
        var scope = ApplicationPermissionScope.from(access.permissions(ownerAccountId));
        var grants = grantRows(appId).stream().map(row -> {
            var permissions = EnumSet.allOf(Permission.class);
            permissions.removeIf(permission -> (permission.mask() & row.getPermissions() & scope.mask()) == 0);
            return new ApplicationPolicy.Grant(row.getKnowledgeBaseId(), permissions);
        }).toList();
        return new ApplicationPolicy(app.isAllowCreate() && scope.create(), app.getRequestsPerMinute(), app.getDailyQuota(),
                app.getKeyExpiresAt(), grants);
    }

    private List<ApplicationGrantEntity> grantRows(UUID appId) {
        return grantMapper.selectList(Wrappers.<ApplicationGrantEntity>lambdaQuery()
                .eq(ApplicationGrantEntity::getApplicationId, appId)
                .orderByAsc(ApplicationGrantEntity::getKnowledgeBaseId));
    }

    private static Map<UUID, Integer> validatePolicy(ApplicationPolicy policy, List<UUID> legacy) {
        Map<UUID, Integer> masks = new HashMap<>();
        if (policy == null) {
            return masks;
        }
        if (legacy != null || policy.grants() == null || policy.requestsPerMinute() < 0 || policy.dailyQuota() < 0) {
            throw invalidApplication("请填写非负额度和逐库授权列表，不能同时指定 knowledgeBaseIds");
        }
        for (var grant : policy.grants()) {
            if (grant == null || grant.knowledgeBaseId() == null || grant.permissions() == null
                    || grant.permissions().stream().anyMatch(Objects::isNull)) {
                throw invalidApplication("请提供有效的知识库和授权列表");
            }
            int mask = grant.permissions().stream().mapToInt(Permission::mask).sum();
            if (masks.put(grant.knowledgeBaseId(), mask) != null) {
                throw invalidApplication("知识库授权不能重复");
            }
        }
        return masks;
    }

    private ApplicationEntity requireOwnedApplication(UUID ownerAccountId, UUID appId, boolean lock) {
        var query = ownedBy(ownerAccountId).eq(ApplicationEntity::getId, requireAppId(appId));
        if (lock) {
            query.last("FOR UPDATE");
        }
        var app = applicationMapper.selectOne(query);
        if (app == null) {
            throw applicationNotFound();
        }
        return app;
    }

    private List<UUID> lockOwnedKnowledgeBases(UUID ownerAccountId, List<UUID> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        if (requested.stream().anyMatch(Objects::isNull)) {
            throw invalidApplication("知识库标识不能为空");
        }

        List<UUID> uniqueIds = requested.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList();
        for (int start = 0; start < uniqueIds.size(); start += GRANT_QUERY_BATCH_SIZE) {
            var batch = uniqueIds.subList(start, Math.min(start + GRANT_QUERY_BATCH_SIZE, uniqueIds.size()));
            var owned = knowledgeBaseMapper.selectList(Wrappers.<KnowledgeBaseEntity>lambdaQuery()
                    .select(KnowledgeBaseEntity::getId)
                    .eq(KnowledgeBaseEntity::getOwnerAccountId, ownerAccountId)
                    .in(KnowledgeBaseEntity::getId, batch)
                    .orderByAsc(KnowledgeBaseEntity::getId)
                    .last("FOR KEY SHARE"));
            if (owned.size() != batch.size()) {
                throw knowledgeBaseNotFound();
            }
        }
        return uniqueIds;
    }

    private void saveGrants(UUID appId, List<UUID> knowledgeBaseIds, Map<UUID, Integer> grants,
                            ApplicationPermissionScope scope) {
        for (UUID knowledgeBaseId : knowledgeBaseIds) {
            var grant = new ApplicationGrantEntity();
            grant.setApplicationId(appId);
            grant.setKnowledgeBaseId(knowledgeBaseId);
            grant.setPermissions(grants.getOrDefault(knowledgeBaseId, Permission.ALL) & scope.mask());
            grantMapper.insert(grant);
        }
    }

    private List<UUID> readGrants(UUID appId) {
        return readGrants(List.of(appId)).getOrDefault(appId, List.of());
    }

    private Map<UUID, List<UUID>> readGrants(List<UUID> appIds) {
        if (appIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<UUID>> grants = new HashMap<>();
        var rows = grantMapper.selectList(Wrappers.<ApplicationGrantEntity>lambdaQuery()
                .select(ApplicationGrantEntity::getApplicationId, ApplicationGrantEntity::getKnowledgeBaseId)
                .in(ApplicationGrantEntity::getApplicationId, appIds)
                .orderByAsc(ApplicationGrantEntity::getKnowledgeBaseId));
        for (var row : rows) {
            grants.computeIfAbsent(row.getApplicationId(), ignored -> new ArrayList<>()).add(row.getKnowledgeBaseId());
        }
        return grants;
    }

    private static LambdaQueryWrapper<ApplicationEntity> ownedBy(UUID ownerAccountId) {
        return Wrappers.<ApplicationEntity>lambdaQuery().eq(ApplicationEntity::getOwnerAccountId, ownerAccountId);
    }

    private static ApplicationResponse toResponse(ApplicationEntity app, List<UUID> knowledgeBaseIds) {
        return new ApplicationResponse(app.getId(), app.getName(), app.isEnabled(), app.getCreatedAt(),
                List.copyOf(knowledgeBaseIds));
    }

    private static String normalizeName(String name) {
        String normalized = name == null ? "" : name.strip();
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > MAX_NAME_LENGTH
                || normalized.indexOf('\0') >= 0 || !UTF_8.newEncoder().canEncode(normalized)) {
            throw invalidApplication("应用名称须包含 1 至 100 个字符");
        }
        return normalized;
    }

    private static UUID requireAppId(UUID appId) {
        if (appId == null) {
            throw invalidApplication("应用标识不能为空");
        }
        return appId;
    }

    static String generateKey() {
        byte[] randomness = new byte[KEY_BYTES];
        RANDOM.nextBytes(randomness);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomness);
    }

    static byte[] digest(String appKey) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(appKey.getBytes(US_ASCII));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("无法计算应用密钥摘要", exception);
        }
    }

    private static KnowledgeApiException invalidApplication(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, ApplicationApiCode.INVALID_APPLICATION, message);
    }

    private static KnowledgeApiException applicationNotFound() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, ApplicationApiCode.APPLICATION_NOT_FOUND, "应用不存在");
    }

    static KnowledgeApiException invalidCredentials() {
        return new KnowledgeApiException(HttpStatus.UNAUTHORIZED, ApplicationApiCode.INVALID_CREDENTIALS, "应用凭据无效");
    }

    private static KnowledgeApiException knowledgeBaseNotFound() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
    }
}
