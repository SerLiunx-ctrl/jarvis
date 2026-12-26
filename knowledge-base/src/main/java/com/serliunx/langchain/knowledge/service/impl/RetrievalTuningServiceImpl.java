package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Report;
import com.serliunx.langchain.knowledge.dto.RetrievalTuning.*;
import com.serliunx.langchain.knowledge.entity.KnowledgeDocumentEntity;
import com.serliunx.langchain.knowledge.entity.KnowledgeSearchRuleEntity;
import com.serliunx.langchain.knowledge.mapper.KnowledgeDocumentMapper;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchRuleMapper;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseService;
import com.serliunx.langchain.knowledge.service.RetrievalTuningService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.*;

/**
 * 维护每库检索术语与干预规则，隔离授权、基线和线上结果缓存。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
public class RetrievalTuningServiceImpl implements RetrievalTuningService {
    private final KnowledgeBaseService libraries;
    private final KnowledgeSearchRuleMapper rules;
    private final KnowledgeDocumentMapper documents;
    private final AccessPolicyService access;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    private void check(UUID owner,UUID library) {
        if (library==null) throw INVALID.error("请选择知识库");
        libraries.find(owner,library);
    }

    private void lock(UUID owner,UUID library) {
        check(owner,library);
        if (rules.touch(owner,library)!=1) throw MISSING.error("知识库不存在");
    }

    /** 先限定知识库，再按关键词、类型和页码查询规则。 */
    @Override
    public PageResult<Rule> list(UUID owner,UUID library,Kind kind,String keyword,PageQuery page) {
        check(owner,library);
        String term=keyword==null || keyword.isBlank()?"":word(keyword);
        var query=Wrappers.<KnowledgeSearchRuleEntity>lambdaQuery()
                .eq(KnowledgeSearchRuleEntity::getKnowledgeBaseId,library)
                .eq(kind!=null,KnowledgeSearchRuleEntity::getKind,kind)
                .and(!term.isEmpty(),q->q.apply("strpos(lower(phrase),lower({0}))>0 OR strpos(lower(aliases),lower({0}))>0",term))
                .orderByDesc(KnowledgeSearchRuleEntity::getUpdatedAt).orderByAsc(KnowledgeSearchRuleEntity::getId);
        var result=rules.selectPage(new Page<>(page.page(),page.size()),query);
        var ids=result.getRecords().stream().map(KnowledgeSearchRuleEntity::getDocumentId).filter(Objects::nonNull).toList();
        var names=names(library,ids);
        return new PageResult<>(result.getRecords().stream().map(r->view(r,names)).toList(),page.page(),page.size(),result.getTotal());
    }

    private Map<UUID,String> names(UUID library,List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return documents.selectList(Wrappers.<KnowledgeDocumentEntity>lambdaQuery()
                .select(KnowledgeDocumentEntity::getId,KnowledgeDocumentEntity::getFileName)
                .eq(KnowledgeDocumentEntity::getKnowledgeBaseId,library).in(KnowledgeDocumentEntity::getId,ids))
                .stream().collect(Collectors.toMap(KnowledgeDocumentEntity::getId,KnowledgeDocumentEntity::getFileName));
    }

    private static Rule view(KnowledgeSearchRuleEntity r,Map<UUID,String> names) {
        return new Rule(r.getId(),r.getKnowledgeBaseId(),r.getKind(),r.getPhrase(),
                r.getAliases().isBlank()?List.of():List.of(r.getAliases().split("\\n")),r.getDocumentId(),
                r.isEnabled(),r.getDocumentId()==null?null:names.get(r.getDocumentId()),r.getUpdatedAt());
    }

    private static String word(String input) {
        String value=Normalizer.normalize(Objects.toString(input,"").strip(),Normalizer.Form.NFKC);
        if (value.isBlank() || value.codePointCount(0,value.length())>120 || value.chars().anyMatch(Character::isISOControl)) {
            throw INVALID.error("术语或问题须为 1 至 120 个字符，不支持换行和控制符");
        }
        return value;
    }

    /** 校验目标归属，在同一事务中刷新缓存版本并保存规则。 */
    @Override
    @Transactional
    public Rule save(UUID owner,Rule input) {
        UUID library=input.knowledgeBaseId();
        lock(owner,library);
        if (input.kind()==null) throw INVALID.error("请选择规则类型");
        var entity=new KnowledgeSearchRuleEntity();
        entity.setId(input.id()==null?UUID.randomUUID():input.id());
        entity.setKnowledgeBaseId(library);
        entity.setKind(input.kind());
        entity.setPhrase(word(input.phrase()));
        entity.setDocumentId(input.documentId());
        entity.setEnabled(!Boolean.FALSE.equals(input.enabled()));
        entity.setUpdatedAt(OffsetDateTime.now());
        var names=names(library,input.documentId()==null?List.of():List.of(input.documentId()));
        if (input.kind()==Kind.SYNONYM) {
            if (input.documentId()!=null || input.aliases()==null || input.aliases().isEmpty() || input.aliases().size()>8) {
                throw INVALID.error("词典每组须提供 1 至 8 个别名，不绑定文档");
            }
            Set<String> seen=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            seen.add(entity.getPhrase());
            var aliases=input.aliases().stream().map(RetrievalTuningServiceImpl::word).toList();
            for (String alias:aliases) if (!seen.add(alias)) throw INVALID.error("组内术语和别名不可重复");
            entity.setAliases(String.join("\n",aliases));
        } else {
            if (names.isEmpty()) throw INVALID.error("请选择本库文档作为干预目标");
            if (input.aliases()!=null && !input.aliases().isEmpty()) throw INVALID.error("文档干预规则不接受别名");
            entity.setAliases("");
        }
        var scope=Wrappers.<KnowledgeSearchRuleEntity>lambdaQuery().eq(KnowledgeSearchRuleEntity::getKnowledgeBaseId,library);
        if (input.id()==null) {
            if (rules.selectCount(scope)>=500) throw CONFLICT.error("单库调优规则上限为 500 条");
            rules.insert(entity);
        } else if (rules.update(entity,scope.eq(KnowledgeSearchRuleEntity::getId,input.id()))!=1) {
            throw MISSING.error("检索规则不存在");
        }
        access.audit(owner,"保存检索规则",entity.getId().toString(),input.kind().name());
        return view(entity,names);
    }

    /** 限定知识库删除规则并使旧缓存失效。 */
    @Override
    @Transactional
    public void delete(UUID owner,UUID library,UUID id) {
        lock(owner,library);
        if (rules.delete(Wrappers.<KnowledgeSearchRuleEntity>lambdaQuery()
                .eq(KnowledgeSearchRuleEntity::getKnowledgeBaseId,library).eq(KnowledgeSearchRuleEntity::getId,id))==0) {
            throw MISSING.error("检索规则不存在");
        }
        access.audit(owner,"移除检索规则",id.toString(),"");
    }

    /** 查询当前监测状态与两份报告的摘要。 */
    @Override
    public Monitor monitor(UUID owner,UUID library) {
        check(owner,library);
        return db.query("""
                SELECT m.evaluation_id,e.name,m.tolerance,m.state,m.checked_at,m.message,b.report::text,l.report::text
                FROM knowledge_search_monitor m JOIN knowledge_search_evaluation e ON e.id=m.evaluation_id
                LEFT JOIN knowledge_search_run b ON b.id=m.baseline LEFT JOIN knowledge_search_run l ON l.id=m.latest
                WHERE m.knowledge_base_id=? AND e.account_id=?
                """,(rs,n)->new Monitor(rs.getObject(1,UUID.class),rs.getString(2),rs.getDouble(3),rs.getString(4),
                rs.getObject(5,OffsetDateTime.class),rs.getString(6),metrics(rs.getString(7)),metrics(rs.getString(8))),
                library,owner).stream().findFirst().orElse(null);
    }

    private Metrics metrics(String raw) {
        if (raw==null) return null;
        var report=json.readValue(raw,Report.class);
        var first=report.results().getFirst();
        return new Metrics(report.runId(),first.hitAtK(),first.recallAtK(),first.mrr(),first.p95Ms());
    }

    /** 绑定本人评测集，更换数据集时清空比较基线。 */
    @Override
    @Transactional
    public void watch(UUID owner,Schedule request) {
        check(owner,request.knowledgeBaseId());
        double tolerance=request.tolerance()==null?0.05:request.tolerance();
        if (!Double.isFinite(tolerance) || tolerance<0 || tolerance>1) throw INVALID.error("允许下降幅度须在 0 到 1 之间");
        if (db.update("""
                INSERT INTO knowledge_search_monitor AS m(knowledge_base_id,evaluation_id,tolerance)
                SELECT b.id,e.id,? FROM knowledge_base b JOIN knowledge_search_evaluation e ON e.account_id=b.owner_account_id
                WHERE b.owner_account_id=? AND b.id=? AND e.id=?
                ON CONFLICT(knowledge_base_id) DO UPDATE SET evaluation_id=excluded.evaluation_id,
                tolerance=excluded.tolerance,baseline=CASE WHEN m.evaluation_id=excluded.evaluation_id THEN m.baseline END,
                latest=CASE WHEN m.evaluation_id=excluded.evaluation_id THEN m.latest END,checked_at=null,
                state='PENDING',snapshot=null,next_check=now(),message=null,lease=null,lease_until=null
                """,tolerance,owner,request.knowledgeBaseId(),request.evaluationId())==0) throw MISSING.error("评测集不存在");
        access.audit(owner,"更新自动评测",request.knowledgeBaseId().toString(),request.evaluationId().toString());
    }

    /** 停止自动评测，移除任务领取凭据，保留评测历史。 */
    @Override
    @Transactional
    public void unwatch(UUID owner,UUID library) {
        check(owner,library);
        db.update("DELETE FROM knowledge_search_monitor WHERE knowledge_base_id=?",library);
        access.audit(owner,"停用自动评测",library.toString(),"");
    }

    /** 仅空闲时能重新排队或将最近成功报告设为基线。 */
    @Override
    @Transactional
    public void trigger(UUID owner,UUID library,boolean accept) {
        check(owner,library);
        String statement=accept
                ? "baseline=latest,state='BASELINE',message='已采用最近报告为基线' WHERE latest IS NOT NULL AND "
                : "state='PENDING',snapshot=null,next_check=now(),message=null WHERE ";
        if (db.update("UPDATE knowledge_search_monitor SET "+statement+
                "knowledge_base_id=? AND state NOT IN ('PENDING','RUNNING')",library)!=1) {
            throw CONFLICT.error("请先配置自动评测，等待本次运行完成后重试");
        }
        access.audit(owner,accept?"更新评测基线":"手动触发评测",library.toString(),"");
    }
}
