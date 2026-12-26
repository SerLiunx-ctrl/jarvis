package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.*;
import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.KnowledgeSearchLabService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;

/**
 * 用数据库短租约触发各知识库的质量回归，每次检索仍通过账号与集群并发门槛。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
@RequiredArgsConstructor
public class RetrievalRegressionWorker {
    private final JdbcTemplate db;
    private final AccessPolicyService access;
    private final KnowledgeSearchLabService lab;
    private final KnowledgeSearchMapper mapper;
    private final ObjectMapper json;

    private record Claim(UUID library,UUID owner,UUID evaluation,String lastSnapshot,double tolerance,
                         String baseline,String datasetRevision) {}

    /** 领取一个到期计划。无需重跑时不计入检索额度。 */
    @Scheduled(fixedDelayString="${jarvis.knowledge.search.monitor-interval:5s}",
            initialDelayString="${jarvis.knowledge.search.monitor-initial-delay:5s}")
    public void poll() {
        UUID lease=UUID.randomUUID();
        var claims=db.query("""
                WITH candidate AS (
                    SELECT m.knowledge_base_id FROM knowledge_search_monitor m
                    WHERE m.next_check<=now() AND (m.lease_until IS NULL OR m.lease_until<=now())
                    ORDER BY m.next_check LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE knowledge_search_monitor m SET lease=?,lease_until=now()+interval '10 minutes',
                    next_check=now()+interval '30 seconds'
                FROM candidate c,knowledge_base b,knowledge_search_evaluation e
                WHERE m.knowledge_base_id=c.knowledge_base_id AND b.id=m.knowledge_base_id
                    AND e.id=m.evaluation_id AND e.account_id=b.owner_account_id
                RETURNING b.id,b.owner_account_id,e.id,m.snapshot,m.tolerance,
                    (SELECT report::text FROM knowledge_search_run WHERE id=m.baseline),e.updated_at::text
                """,(rs,n)->new Claim(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),
                rs.getString(4),rs.getDouble(5),rs.getString(6),rs.getString(7)),lease);
        if (claims.isEmpty()) return;
        Claim claim=claims.getFirst();
        try {
            check(claim,lease);
            var snapshot=snapshot(claim);
            if(snapshot.equals(claim.lastSnapshot())) {
                db.update("UPDATE knowledge_search_monitor SET lease=null,lease_until=null WHERE lease=?",lease);
                return;
            }
            db.update("UPDATE knowledge_search_monitor SET state='RUNNING',message=null WHERE lease=?",lease);
            var plan=new Plan("单库自动回归",List.of(claim.library()),null,null);
            var run=lab.runChecked(claim.owner(),new Run(claim.evaluation(),List.of(plan)),()->check(claim,lease));
            if (!snapshot.equals(snapshot(claim))) {
                db.update("""
                        UPDATE knowledge_search_monitor SET state='PENDING',snapshot=null,lease=null,lease_until=null,
                        message='评测过程中索引变更，将按新版本重试' WHERE lease=?
                        """,lease);
                return;
            }
            boolean fresh=claim.baseline()==null || claim.lastSnapshot()!=null
                    && !claim.lastSnapshot().startsWith(claim.datasetRevision()+"|");
            var baseline=fresh?run:json.readValue(claim.baseline(),Report.class);
            boolean drop=regressed(baseline.results().getFirst(),run.results().getFirst(),claim.tolerance());
            db.update("""
                    UPDATE knowledge_search_monitor SET baseline=?,latest=?,snapshot=?,checked_at=now(),state=?,
                    message=?,lease=null,lease_until=null WHERE lease=? AND lease_until>now()
                    """,baseline.runId(),run.runId(),snapshot,fresh?"BASELINE":drop?"REGRESSION":"PASS",
                    fresh?"已建立当前题集的评测基线":drop?"有质量指标下降超出容差，请检查报告":"各项质量指标均在容差内",lease);
        } catch (CancellationException ignored) {
            // 计划已被删除、修改或由其他实例接管。
        } catch (RuntimeException ex) {
            db.update("""
                UPDATE knowledge_search_monitor SET state='FAILED',message=?,lease=null,lease_until=null,
                snapshot=null,next_check=now()+interval '1 hour',checked_at=now() WHERE lease=?
                """,ex instanceof ApiException?"权限、额度或索引不可用，请检查并重试":"评测暂时失败，稍后自动重试",lease);
        }
    }

    private String snapshot(Claim claim) {
        return claim.datasetRevision()+"|"+mapper.findCacheRevisions(claim.owner(), List.of(claim.library())).getFirst();
    }

    private void check(Claim c,UUID lease) {
        var permissions=access.permissions(c.owner());
        if (!permissions.containsAll(List.of("kb:search","kb:evaluate","kb:tuning"))) {
            throw com.serliunx.langchain.knowledge.service.AdministrationCode.DENIED.error("未获自动评测权限");
        }
        if(db.update("""
                UPDATE knowledge_search_monitor m SET lease_until=now()+interval '10 minutes'
                FROM knowledge_search_evaluation e WHERE lease=? AND lease_until>now() AND e.id=m.evaluation_id
                  AND e.updated_at::text=?
                """,lease,c.datasetRevision())!=1) throw new CancellationException();
    }

    static boolean regressed(Result baseline,Result latest,double tolerance) {
        return baseline.hitAtK()-latest.hitAtK()>tolerance+1e-9
                || baseline.recallAtK()-latest.recallAtK()>tolerance+1e-9
                || baseline.mrr()-latest.mrr()>tolerance+1e-9;
    }
}
