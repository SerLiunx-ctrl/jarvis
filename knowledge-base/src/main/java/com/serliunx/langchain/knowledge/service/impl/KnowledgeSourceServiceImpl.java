package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeSource;
import com.serliunx.langchain.knowledge.entity.KnowledgeSourceEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSourceMapper;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.KnowledgeSourceCode;
import com.serliunx.langchain.knowledge.service.KnowledgeSourceService;
import com.serliunx.langchain.knowledge.source.SourceConnections;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 在账号和知识库归属范围内管理只读数据源及同步排队状态。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class KnowledgeSourceServiceImpl implements KnowledgeSourceService {
    private final KnowledgeSourceMapper sources;
    private final KnowledgeBaseService libraries;
    private final SourceConnections connections;

    KnowledgeSourceServiceImpl(KnowledgeSourceMapper sources, KnowledgeBaseService libraries, SourceConnections connections) {
        this.sources = sources;
        this.libraries = libraries;
        this.connections = connections;
    }

    /** 获取账号可使用的连接。{@inheritDoc} */
    @Override
    public KnowledgeSource.Options options(UUID owner) {
        return connections.options(owner);
    }

    /** 在授权范围内分页查询数据源。{@inheritDoc} */
    @Override
    public PageResult<KnowledgeSource> list(UUID owner, UUID knowledgeBaseId, PageQuery page) {
        if (knowledgeBaseId != null) {
            libraries.find(owner, knowledgeBaseId);
        }
        var rows = sources.selectPage(new Page<>(page.page(), page.size()), Wrappers.<KnowledgeSourceEntity>lambdaQuery()
                .eq(KnowledgeSourceEntity::getOwnerAccountId, owner)
                .eq(knowledgeBaseId != null, KnowledgeSourceEntity::getKnowledgeBaseId, knowledgeBaseId)
                .orderByDesc(KnowledgeSourceEntity::getCreatedAt, KnowledgeSourceEntity::getId));
        return new PageResult<>(rows.getRecords().stream().map(KnowledgeSourceServiceImpl::view).toList(),
                rows.getCurrent(), rows.getSize(), rows.getTotal());
    }

    /** 创建来源并安排首次同步。{@inheritDoc} */
    @Override
    @Transactional
    public KnowledgeSource create(UUID owner, KnowledgeSource.Create create) {
        validate(create.name(), create.intervalMinutes());
        if (create.knowledgeBaseId() != null) {
            libraries.find(owner, create.knowledgeBaseId());
        }
        var location = create.location() == null ? "" : create.location().strip();
        var alias = create.connectionName() == null || create.connectionName().isBlank()
                ? null : create.connectionName().strip();
        connections.validate(owner, create.sourceType(), location, alias);
        var row = new KnowledgeSourceEntity();
        row.setOwnerAccountId(owner);
        row.setKnowledgeBaseId(create.knowledgeBaseId());
        row.setName(create.name().strip());
        row.setSourceType(create.sourceType().name());
        row.setLocation(location);
        row.setConnectionName(alias);
        row.setIntervalMinutes(create.intervalMinutes());
        try {
            sources.insert(row);
        } catch (DuplicateKeyException exception) {
            throw new ApiException(HttpStatus.CONFLICT, KnowledgeSourceCode.ALREADY_EXISTS, "此位置已配置数据源");
        }
        return view(lock(owner, row.getId()));
    }

    /** 修改同步名称和频率。{@inheritDoc} */
    @Override
    @Transactional
    public KnowledgeSource update(UUID owner, KnowledgeSource.Update update) {
        validate(update.name(), update.intervalMinutes());
        var row = lock(owner, update.sourceId());
        var patch = Wrappers.<KnowledgeSourceEntity>lambdaUpdate()
                .eq(KnowledgeSourceEntity::getOwnerAccountId, owner)
                .eq(KnowledgeSourceEntity::getId, update.sourceId())
                .set(KnowledgeSourceEntity::getName, update.name().strip())
                .set(KnowledgeSourceEntity::getIntervalMinutes, update.intervalMinutes());
        if (!pending(row) && update.intervalMinutes() != row.getIntervalMinutes()) {
            patch.set(KnowledgeSourceEntity::getNextRunAt, update.intervalMinutes() == 0
                    ? null : OffsetDateTime.now().plusMinutes(update.intervalMinutes()));
        }
        sources.update(patch);
        return view(lock(owner, row.getId()));
    }

    /** 为账号数据源安排立即同步。{@inheritDoc} */
    @Override
    @Transactional
    public KnowledgeSource sync(UUID owner, UUID sourceId) {
        var row = lock(owner, sourceId);
        if (pending(row)) {
            throw new ApiException(HttpStatus.CONFLICT, KnowledgeSourceCode.BUSY, "数据源已有同步任务");
        }
        sources.update(Wrappers.<KnowledgeSourceEntity>lambdaUpdate()
                .eq(KnowledgeSourceEntity::getOwnerAccountId, owner).eq(KnowledgeSourceEntity::getId, sourceId)
                .set(KnowledgeSourceEntity::getStatus, "QUEUED").setSql("next_run_at = now()"));
        return view(lock(owner, sourceId));
    }

    /** 删除本账号配置并使在途领取标识失效。{@inheritDoc} */
    @Override
    public void delete(UUID owner, UUID sourceId) {
        if (sources.delete(Wrappers.<KnowledgeSourceEntity>lambdaQuery()
                .eq(KnowledgeSourceEntity::getOwnerAccountId, owner)
                .eq(KnowledgeSourceEntity::getId, sourceId)) == 0) {
            throw missing();
        }
    }

    private KnowledgeSourceEntity lock(UUID owner, UUID id) {
        if (id == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "须指定数据源标识");
        }
        var row = sources.selectOne(Wrappers.<KnowledgeSourceEntity>lambdaQuery()
                .eq(KnowledgeSourceEntity::getOwnerAccountId, owner)
                .eq(KnowledgeSourceEntity::getId, id).last("FOR UPDATE"));
        if (row == null) {
            throw missing();
        }
        return row;
    }

    private static boolean pending(KnowledgeSourceEntity row) {
        return "QUEUED".equals(row.getStatus()) || "RUNNING".equals(row.getStatus());
    }

    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, KnowledgeSourceCode.NOT_FOUND, "数据源不存在");
    }

    private static void validate(String name, int minutes) {
        if (name == null || name.isBlank() || name.length() > 100 || name.chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "请输入 1 至 100 字的数据源名称");
        }
        if (minutes != 0 && (minutes < 5 || minutes > 43200)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, "同步间隔须为 0 或 5 至 43200 分钟");
        }
    }

    private static KnowledgeSource view(KnowledgeSourceEntity row) {
        return new KnowledgeSource(row.getId(), row.getKnowledgeBaseId(), row.getName(),
                KnowledgeSource.Type.valueOf(row.getSourceType()), row.getLocation(), row.getConnectionName(),
                row.getIntervalMinutes(), row.getStatus(), "RUNNING".equals(row.getStatus()) ? null : row.getNextRunAt(),
                row.getFinishedAt(), row.getMessage());
    }
}
