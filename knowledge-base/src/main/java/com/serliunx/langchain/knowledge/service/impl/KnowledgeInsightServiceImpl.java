package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy.Permission;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.KnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.*;
import com.serliunx.langchain.knowledge.dto.TableAnalysis.*;
import com.serliunx.langchain.knowledge.entity.KnowledgeBaseEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeFileEntity;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentChunker.InvalidDocumentException;
import com.serliunx.langchain.knowledge.index.KnowledgeDocumentInput;
import com.serliunx.langchain.knowledge.index.StructuredTableEngine;
import com.serliunx.langchain.knowledge.mapper.KnowledgeBaseMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeInsightMapper;
import com.serliunx.langchain.knowledge.service.*;
import com.serliunx.langchain.knowledge.storage.KnowledgeDocumentStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * 执行受账号、知识库和当前索引范围约束的表格分析与知识质量诊断。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
class KnowledgeInsightServiceImpl implements KnowledgeInsightService {
    private final KnowledgeBaseService bases;
    private final KnowledgeInsightMapper analysis;
    private final KnowledgeDocumentStorage storage;
    private final ApplicationService applications;
    private final ApplicationGuard appGuard;
    private final WorkloadService workload;
    private final ResourceUsageService quota;
    private final KnowledgeBaseMapper libraries;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeDocumentMembershipService membership;
    private final AccessPolicyService policy;

    @Value("${spring.servlet.multipart.max-file-size:200MB}")
    private DataSize limit;

    /** 从当前账号的可用表格中按名称筛选及分页。 */
    @Override
    public PageResult<SheetSource> tables(UUID owner, UUID library, String name, PageQuery page) {
        var base = bases.find(owner,library);
        String term = Objects.toString(name,"").strip();
        return new PageResult<>(analysis.tables(owner,base,term,page.size(),(page.page()-1L)*page.size()),
                page.page(),page.size(),analysis.countTables(owner,base,term));
    }

    /** 开放访问同时要求逐库检索和文档读取能力。 */
    @Override
    public Result query(ApplicationPrincipal app, Request request) {
        checkGrant(app, request);
        Result result = query(app.ownerAccountId(), request);
        // 读取远程大文件期间可能发生权限回收，交付结果前再确认一次。
        policy.require(app.ownerAccountId(), "open:table:query");
        checkGrant(app, request);
        return result;
    }

    private void checkGrant(ApplicationPrincipal app, Request request) {
        UUID library=request.knowledgeBaseId();
        applications.requireKnowledgeBase(app, library, Permission.SEARCH);
        applications.requireKnowledgeBase(app, library, Permission.READ_DOCUMENTS);
        appGuard.requirePublished(app, library, request.documentId());
        if (request.compare()!=null) appGuard.requirePublished(app, library, request.compare().documentId());
    }

    /** 先验证两张表格引用及其版本，再读取原件并计入共享检索额度。 */
    @Override
    public Result query(UUID owner, Request request) {
        if (request.knowledgeBaseId()==null || request.documentId()==null
                || request.compare()!=null && request.compare().documentId()==null) {
            throw invalid("请选择知识库和需要查询的文档");
        }
        var base = bases.find(owner,request.knowledgeBaseId());
        var source = table(owner,base,request.documentId());
        var previous = request.compare()==null ? null : table(owner,base,request.compare().documentId());
        return workload.search(owner, () -> {
            quota.search(owner);
            try {
                int bytes = KnowledgeDocumentInput.limit(limit);
                StructuredTableEngine engine;
                try (var input = open(source)) {
                    engine = new StructuredTableEngine(input,bytes,source.getFormat(),request);
                }
                Result result;
                if (previous == null) {
                    result = engine.query();
                } else {
                    try (var input = open(previous)) {
                        result = engine.compare(input, bytes, previous.getFormat());
                    }
                }
                // 重新核对有效期、禁用切片、人工编辑状态及文件版本，避免返回读取期间失效的原文。
                var latest = bases.find(owner, request.knowledgeBaseId());
                verifyTable(owner, latest, request.documentId(), source);
                if (previous != null) verifyTable(owner, latest, request.compare().documentId(), previous);
                return result;
            } catch (InvalidDocumentException failure) {
                throw new ApiException(HttpStatus.BAD_REQUEST,KnowledgeInsightCode.INVALID_TABLE,failure.getMessage());
            } catch (IOException failure) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,CommonApiCode.SERVICE_UNAVAILABLE,"无法读取工作表原文件");
            }
        });
    }

    private KnowledgeFileEntity table(UUID owner, KnowledgeBaseResponse kb, UUID id) {
        var file = analysis.table(owner,kb,id);
        if (file==null) throw new ApiException(HttpStatus.NOT_FOUND,KnowledgeDocumentApiCode.DOCUMENT_NOT_FOUND,
                "表格不存在或没有完整可查询的生效索引");
        return file;
    }

    private void verifyTable(UUID owner, KnowledgeBaseResponse kb, UUID id, KnowledgeFileEntity source) {
        var latest = table(owner, kb, id);
        if (!source.storageId().equals(latest.storageId())
                || !Objects.equals(source.getCurrentVersion(), latest.getCurrentVersion())) {
            throw new ApiException(HttpStatus.CONFLICT, KnowledgeInsightCode.STALE_EVIDENCE,
                    "表格版本已变更，请重新执行查询");
        }
    }

    private InputStream open(KnowledgeFileEntity file) throws IOException {
        return storage.openFile(file.getOwnerAccountId(),file.storageId(),file.getLegacyKnowledgeBaseId(),file.getStorageBucket());
    }

    /** 按问题中的实体扩展邻接关系，最多探索三跳。 */
    @Override
    public Graph graph(UUID owner, UUID library, String question, int hops, PageQuery page) {
        var base = bases.find(owner,library);
        String term = Objects.toString(question,"").strip();
        if (hops<1 || hops>3 || term.length()>500) throw invalid("图谱支持 1 到 3 跳，问题最多 500 字");
        return workload.search(owner, () -> {
            quota.search(owner);
            return new EvidenceGraph(analysis.passages(owner,base)).traverse(term,hops,page);
        });
    }

    /** 汇总全部文档和启用切片指标，并展示可定位的重复及冲突证据。 */
    @Override
    public Health health(UUID owner, UUID library, String kind, PageQuery page) {
        if (!Set.of("all","duplicate","conflict").contains(kind)) throw invalid("请选择有效的诊断类型");
        var base = bases.find(owner,library);
        var counters = analysis.counters(owner,base);
        var pieces = analysis.passages(owner,base);
        var graph = new EvidenceGraph(pieces);
        var quality = new InsightQuality();
        var duplicates = quality.duplicates(pieces.subList(0,Math.min(2000,pieces.size())));
        var rows = new ArrayList<Issue>();
        if (!"duplicate".equals(kind)) rows.addAll(graph.conflicts());
        if (!"conflict".equals(kind)) rows.addAll(duplicates);
        Double coverage = counters.documents()==0 ? null : 100.0*counters.searchable()/counters.documents();
        return new Health(counters,coverage,Math.min(2000,pieces.size()),
                counters.chunks()>pieces.size() || graph.limited() || quality.limited(),
                duplicates.size(),graph.conflicts().size(),EvidenceGraph.page(page,rows));
    }

    /** 在引用删除前锁定知识库及两个文档，重新检查版本和正文相似度，避免误删最新索引。 */
    @Override
    @Transactional
    public void deduplicate(UUID owner, Deduplicate input) {
        if (input.knowledgeBaseId()==null || input.keepDocumentId()==null || input.removeDocumentId()==null
                || input.keepDocumentId().equals(input.removeDocumentId())) throw invalid("请选择同库内两份不同的文档");
        var library = libraries.selectOne(Wrappers.<KnowledgeBaseEntity>lambdaQuery()
                .eq(KnowledgeBaseEntity::getOwnerAccountId,owner)
                .eq(KnowledgeBaseEntity::getId,input.knowledgeBaseId()).last("FOR UPDATE"));
        if (library==null) throw new ApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND,"知识库不存在");
        var ids = List.of(input.keepDocumentId(),input.removeDocumentId());
        var docs = documents.selectList(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,library.getId())
                .in(KnowledgeDocumentEntity::getId,ids).orderByAsc(KnowledgeDocumentEntity::getId).last("FOR UPDATE"));
        if (docs.size()!=2 || docs.stream().anyMatch(d -> !Objects.equals(d.getSearchRevision(),
                d.getId().equals(input.keepDocumentId()) ? input.keepRevision() : input.removeRevision()))) {
            throw stale();
        }
        var pieces = analysis.pair(owner,bases.find(owner,library.getId()),input.keepDocumentId(),input.removeDocumentId());
        var issues = new InsightQuality().duplicates(pieces);
        if (issues.size()!=1 || pieces.stream().noneMatch(p -> p.documentId().equals(input.keepDocumentId())
                && p.chunkId().equals(input.keepChunkId())) || pieces.stream().noneMatch(p -> p.documentId().equals(input.removeDocumentId())
                && p.chunkId().equals(input.removeChunkId()))) throw stale();
        membership.unlink(owner,library.getId(),input.removeDocumentId());
        policy.audit(owner,"移除重复引用",input.removeDocumentId().toString(),"保留文档 "+input.keepDocumentId());
    }

    private ApiException invalid(String reason) {
        return new ApiException(HttpStatus.BAD_REQUEST,KnowledgeInsightCode.INVALID_ANALYSIS,reason);
    }

    private ApiException stale() {
        return new ApiException(HttpStatus.CONFLICT,KnowledgeInsightCode.STALE_EVIDENCE,"重复证据或文档已变化，请刷新后重试");
    }
}
