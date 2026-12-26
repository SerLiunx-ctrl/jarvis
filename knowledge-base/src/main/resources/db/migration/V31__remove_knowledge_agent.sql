-- V28、V29 可能已部署，保留 Flyway 历史。任务中心和通知只跟踪知识库任务。
CREATE OR REPLACE VIEW kb_work_item AS
SELECT b.owner_account_id AS owner,'DOCUMENT' AS kind, d.id AS id,b.id AS "knowledgeBaseId",
    b.name AS library, f.file_name AS name, CASE WHEN d.paused THEN 'PAUSED'
      WHEN d.status='FAILED' AND d.last_error='用户已取消' THEN 'CANCELLED' ELSE d.status END AS state,
    d.index_stage AS stage,d.index_processed_chunks AS processed,d.index_total_chunks AS total,
    d.last_error AS error,coalesce(d.index_progress_at,d.created_at) AS "updatedAt"
FROM knowledge_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id JOIN knowledge_file f ON f.id=d.file_id
UNION ALL
SELECT b.owner_account_id,'REBUILD',j.id,b.id,b.name,'整库重建 · '||j.model,
    CASE WHEN j.paused THEN 'PAUSED' WHEN j.error='用户已取消' THEN 'CANCELLED' ELSE j.status END,
    NULL,j.processed,j.total,j.error,j.updated_at FROM knowledge_rebuild j JOIN knowledge_base b ON b.id=j.knowledge_base_id;

-- 保留 V30 的快照用量统计，将其底层查询恢复为 V28 前的知识库计量。
DROP FUNCTION sys_quota_before_snapshots(uuid);
ALTER FUNCTION sys_quota_before_jobs(uuid) RENAME TO sys_quota_before_snapshots;

-- 先通过任务触发器归还已占用的并发队列额度，保留其他任务和账号用量。
DELETE FROM kb_agent_job WHERE state IN ('PENDING','PROCESSING','PAUSED');
DELETE FROM kb_notice_read WHERE notice_id LIKE 'AGENT%';
DROP TABLE kb_agent_job, kb_agent_feedback;
DROP FUNCTION kb_agent_usage();

DELETE FROM sys_account_permission WHERE permission='kb:assistant' OR permission LIKE 'open:agent:%';
DELETE FROM sys_role_permission WHERE permission='kb:assistant' OR permission LIKE 'open:agent:%';
DELETE FROM sys_permission WHERE code='kb:assistant' OR code LIKE 'open:agent:%';
