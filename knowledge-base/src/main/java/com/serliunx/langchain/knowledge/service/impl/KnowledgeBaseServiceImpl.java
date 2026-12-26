package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseFilterOptionsResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseRequest;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseSummaryResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseSummaryResponse.ApplicationReference;
import com.serliunx.langchain.knowledge.entity.KnowledgeBaseEntity;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexSettings;
import com.serliunx.langchain.knowledge.index.KnowledgeIndexSettingsResolver;
import com.serliunx.langchain.knowledge.mapper.KnowledgeBaseMapper;
import com.serliunx.langchain.knowledge.service.AuthService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeDocumentMembershipService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 管理按所属账号隔离的知识库，并解析及保存各知识库的索引设置。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Service
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private static final int MAX_NAME_LENGTH = 100;
    private static final String OWNED_APPLICATION_BINDING = """
            SELECT 1 FROM knowledge_application_grant binding
            JOIN knowledge_application app ON app.id = binding.application_id
            WHERE binding.knowledge_base_id = knowledge_base.id AND app.owner_account_id = knowledge_base.owner_account_id
            """;

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final AuthService authService;
    private final KnowledgeDocumentMembershipService membershipService;
    private final KnowledgeIndexSettingsResolver indexSettingsResolver;
    private final com.serliunx.langchain.knowledge.index.DocumentProcessing processing;

    /**
     * 创建用于管理账号所属知识库的服务。
     *
     * @param knowledgeBaseMapper 知识库数据访问组件
     * @param authService 用于确认所属账号存在的服务
     * @param membershipService 为知识库建立文档引用的服务
     * @param indexSettingsResolver 用于解析默认值并校验索引设置的组件
     * @param processing 解析规则校验及持久化组件
     */
    public KnowledgeBaseServiceImpl(KnowledgeBaseMapper knowledgeBaseMapper, AuthService authService,
                                    KnowledgeDocumentMembershipService membershipService,
                                    KnowledgeIndexSettingsResolver indexSettingsResolver,
                                    com.serliunx.langchain.knowledge.index.DocumentProcessing processing) {
        this.processing=processing;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.authService = authService;
        this.membershipService = membershipService;
        this.indexSettingsResolver = indexSettingsResolver;
    }

    /**
     * 校验名称和所属账号，保存补齐默认值的索引设置并回读新建知识库。
     *
     * @param ownerAccountId 所属账号标识
     * @param request 包含名称和可选索引设置的创建请求
     * @param fileIds 在同一事务内引用的账号文件标识列表
     * @return 新建知识库的信息和索引设置
     * @throws ApiException 所属账号不存在或名称、索引设置无效时抛出
     * @throws IllegalStateException 数据库未返回新知识库标识时抛出
     */
    @Override
    @Transactional
    public KnowledgeBaseResponse create(UUID ownerAccountId, KnowledgeBaseRequest request, List<UUID> fileIds) {
        return create(ownerAccountId,request,fileIds,null);
    }

    /** 在同一事务内保存知识库、解析配置及初始引用。 */
    @Override
    @Transactional
    public KnowledgeBaseResponse create(UUID ownerAccountId, KnowledgeBaseRequest request, List<UUID> fileIds,
                                        com.serliunx.langchain.knowledge.dto.Processing.Rules rules) {
        String normalizedName = normalizeName(request.name());
        authService.findAccount(ownerAccountId);

        var knowledgeBase = new KnowledgeBaseEntity();
        knowledgeBase.setOwnerAccountId(ownerAccountId);
        knowledgeBase.setName(normalizedName);
        var fallback=indexSettingsResolver.defaults();
        if (rules!=null) {
            processing.checked(rules);
            fallback=indexSettingsResolver.resolve(null,null,null,rules.chunkSizeCharacters(),rules.chunkOverlapCharacters(),fallback);
        }
        var settings = resolveIndexSettings(request, fallback);
        applyIndexSettings(knowledgeBase, settings);
        knowledgeBaseMapper.insert(knowledgeBase);

        UUID id = knowledgeBase.getId();
        if (id == null) {
            throw new IllegalStateException("数据库未返回新知识库标识");
        }
        if (rules!=null) processing.store(id,rules);
        for (UUID fileId : fileIds.stream().distinct().sorted().toList()) {
            membershipService.link(ownerAccountId, id, fileId, settings, null, null);
        }
        return find(ownerAccountId, id);
    }

    /**
     * 通过数据库筛选当前账号的知识库，再分页并补齐应用关系。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<KnowledgeBaseSummaryResponse> list(UUID ownerAccountId, PageQuery pagination, String name,
                                                         String embeddingModel, UUID appId, Boolean bound) {
        if ((name != null && name.indexOf('\0') >= 0) || (embeddingModel != null && embeddingModel.indexOf('\0') >= 0)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "搜索词不能包含空字符");
        }
        if (appId != null && Boolean.FALSE.equals(bound)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "筛选未绑定知识库时不能指定应用");
        }
        String term = name == null || name.isBlank() ? null : name.strip();
        String model = embeddingModel == null || embeddingModel.isBlank() ? null : embeddingModel.strip();
        var query = ownedBy(ownerAccountId)
                .apply(term != null, "strpos(lower(name), lower({0})) > 0", term)
                .apply(model != null, "COALESCE(embedding_model, {0}) = {1}", indexSettingsResolver.defaults().embeddingModel(), model)
                .apply(appId != null, "EXISTS (" + OWNED_APPLICATION_BINDING + " AND app.id = {0})", appId)
                .exists(appId == null && Boolean.TRUE.equals(bound), OWNED_APPLICATION_BINDING)
                .notExists(Boolean.FALSE.equals(bound), OWNED_APPLICATION_BINDING)
                .orderByDesc(KnowledgeBaseEntity::getUpdatedAt, KnowledgeBaseEntity::getId);
        var page = knowledgeBaseMapper.selectPage(new Page<>(pagination.page(), pagination.size()), query);
        if (page.getRecords().isEmpty()) {
            return new PageResult<>(List.of(), page.getCurrent(), page.getSize(), page.getTotal());
        }
        var ids = page.getRecords().stream().map(KnowledgeBaseEntity::getId).toList();
        var counts = knowledgeBaseMapper.findDocumentCounts(ownerAccountId, ids).stream().collect(Collectors.toMap(
                KnowledgeBaseMapper.DocumentCount::knowledgeBaseId, KnowledgeBaseMapper.DocumentCount::count));
        var applications = knowledgeBaseMapper.findApplicationBindings(ownerAccountId, ids).stream().collect(Collectors.groupingBy(
                KnowledgeBaseMapper.ApplicationBinding::knowledgeBaseId,
                Collectors.mapping(app -> new ApplicationReference(app.appId(), app.name(), app.enabled()), Collectors.toList())));
        var records = page.getRecords().stream().map(knowledgeBase -> new KnowledgeBaseSummaryResponse(toResponse(knowledgeBase),
                counts.getOrDefault(knowledgeBase.getId(), 0L), applications.getOrDefault(knowledgeBase.getId(), List.of()))).toList();
        return new PageResult<>(records, page.getCurrent(), page.getSize(), page.getTotal());
    }

    /**
     * 读取当前账号的筛选选项，供平台按模型与应用筛选知识库。
     *
     * {@inheritDoc}
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeBaseFilterOptionsResponse filterOptions(UUID ownerAccountId) {
        return new KnowledgeBaseFilterOptionsResponse(
                knowledgeBaseMapper.findEmbeddingModels(ownerAccountId, indexSettingsResolver.defaults().embeddingModel()),
                knowledgeBaseMapper.findBoundApplications(ownerAccountId));
    }

    /**
     * 批量校验知识库归属并返回当前索引配置。
     *
     * {@inheritDoc}
     */
    @Override
    public List<KnowledgeBaseResponse> findAll(UUID ownerAccountId, List<UUID> ids) {
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "至少选择一个知识库");
        }
        var distinctIds = new HashSet<>(ids);
        var matches = knowledgeBaseMapper.selectList(ownedBy(ownerAccountId).in(KnowledgeBaseEntity::getId, distinctIds)
                .orderByAsc(KnowledgeBaseEntity::getId));
        if (matches.size() != distinctIds.size()) {
            throw notFound();
        }
        return matches.stream().map(this::toResponse).toList();
    }

    /**
     * 在同一次查询中按所属账号和知识库标识查找指定记录。
     *
     * @param ownerAccountId 所属账号标识
     * @param id 知识库标识
     * @return 知识库的信息和当前有效的索引设置
     * @throws KnowledgeApiException 当前账号名下没有该知识库时抛出
     */
    @Override
    public KnowledgeBaseResponse find(UUID ownerAccountId, UUID id) {
        return Optional.ofNullable(knowledgeBaseMapper.selectOne(ownedBy(ownerAccountId)
                        .eq(KnowledgeBaseEntity::getId, id)))
                .map(this::toResponse)
                .orElseThrow(KnowledgeBaseServiceImpl::notFound);
    }

    /**
     * 锁定当前账号拥有的记录，更新索引配置或对应用开放的状态并回读。
     *
     * @param ownerAccountId 所属账号标识
     * @param id 知识库标识
     * @param request 包含待修改的名称或索引设置的请求
     * @param enabled 对应用开放的开关，为 {@code null} 时保留当前值
     * @return 更新后的知识库信息
     * @throws ApiException 当前账号名下没有该知识库或名称、索引设置无效时抛出
     */
    @Override
    @Transactional
    public KnowledgeBaseResponse update(UUID ownerAccountId, UUID id, KnowledgeBaseRequest request, Boolean enabled) {
        String normalizedName = request.name() == null ? null : normalizeName(request.name());
        var current = Optional.ofNullable(knowledgeBaseMapper.selectOne(ownedBy(ownerAccountId)
                        .eq(KnowledgeBaseEntity::getId, id)
                        .last("FOR UPDATE")))
                .orElseThrow(KnowledgeBaseServiceImpl::notFound);
        var changes = new KnowledgeBaseEntity();
        changes.setEnabled(enabled);
        changes.setName(normalizedName == null ? current.getName() : normalizedName);
        applyIndexSettings(changes, resolveIndexSettings(request, indexSettingsResolver.forKnowledgeBase(current)));
        int affectedRows = knowledgeBaseMapper.update(changes, Wrappers.<KnowledgeBaseEntity>lambdaUpdate()
                .eq(KnowledgeBaseEntity::getOwnerAccountId, ownerAccountId)
                .eq(KnowledgeBaseEntity::getId, id)
                .setSql("updated_at = clock_timestamp(), search_revision = gen_random_uuid()"));
        if (affectedRows == 0) {
            throw notFound();
        }
        return find(ownerAccountId, id);
    }

    /**
     * 按所属账号和知识库标识删除知识库及其文档引用与索引。
     *
     * @param ownerAccountId 所属账号标识
     * @param id 知识库标识
     * @throws KnowledgeApiException 当前账号名下没有该知识库时抛出
     */
    @Override
    @Transactional
    public void delete(UUID ownerAccountId, UUID id) {
        int affectedRows = knowledgeBaseMapper.delete(ownedBy(ownerAccountId).eq(KnowledgeBaseEntity::getId, id));
        if (affectedRows == 0) {
            throw notFound();
        }
    }

    private static LambdaQueryWrapper<KnowledgeBaseEntity> ownedBy(UUID ownerAccountId) {
        return Wrappers.<KnowledgeBaseEntity>lambdaQuery().eq(KnowledgeBaseEntity::getOwnerAccountId, ownerAccountId);
    }

    private static String normalizeName(String name) {
        String normalizedName = name == null ? "" : name.strip();
        if (normalizedName.isEmpty() || normalizedName.codePointCount(0, normalizedName.length()) > MAX_NAME_LENGTH
                || normalizedName.indexOf('\0') >= 0 || !UTF_8.newEncoder().canEncode(normalizedName)) {
            throw new KnowledgeApiException(HttpStatus.BAD_REQUEST, KnowledgeBaseApiCode.INVALID_NAME,
                    "知识库名称须包含 1 至 100 个字符");
        }
        return normalizedName;
    }

    private static KnowledgeApiException notFound() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,
                "知识库不存在");
    }

    private KnowledgeIndexSettings resolveIndexSettings(KnowledgeBaseRequest request, KnowledgeIndexSettings fallback) {
        return indexSettingsResolver.resolve(request.embeddingProvider(), request.embeddingModel(),
                request.embeddingDimensions(), request.chunkSizeCharacters(), request.chunkOverlapCharacters(), fallback);
    }

    private static void applyIndexSettings(KnowledgeBaseEntity knowledgeBase, KnowledgeIndexSettings settings) {
        knowledgeBase.setEmbeddingProvider(settings.embeddingProvider());
        knowledgeBase.setEmbeddingModel(settings.embeddingModel());
        knowledgeBase.setEmbeddingDimensions(settings.embeddingDimensions());
        knowledgeBase.setChunkSizeCharacters(settings.chunkSizeCharacters());
        knowledgeBase.setChunkOverlapCharacters(settings.chunkOverlapCharacters());
    }

    private KnowledgeBaseResponse toResponse(KnowledgeBaseEntity knowledgeBase) {
        KnowledgeIndexSettings settings = indexSettingsResolver.forKnowledgeBase(knowledgeBase);
        return new KnowledgeBaseResponse(knowledgeBase.getId(), knowledgeBase.getName(),
                Boolean.TRUE.equals(knowledgeBase.getEnabled()), knowledgeBase.getCreatedAt(), knowledgeBase.getUpdatedAt(),
                settings.embeddingProvider(), settings.embeddingModel(), settings.embeddingDimensions(),
                settings.chunkSizeCharacters(), settings.chunkOverlapCharacters());
    }
}
