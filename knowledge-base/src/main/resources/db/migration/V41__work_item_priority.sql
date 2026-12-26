-- 草稿与审核记录由发布页维护，任务中心仅展示可调度任务及其实际优先级。
CREATE OR REPLACE VIEW kb_work_item AS
SELECT b.owner_account_id AS owner,'DOCUMENT' AS kind, d.id AS id,b.id AS "knowledgeBaseId",
    b.name AS library, f.file_name AS name, CASE WHEN d.paused THEN 'PAUSED'
      WHEN d.status='FAILED' AND d.last_error='用户已取消' THEN 'CANCELLED' ELSE d.status END AS state,
    d.index_stage AS stage,d.index_processed_chunks AS processed,d.index_total_chunks AS total,
    d.last_error AS error,coalesce(d.index_progress_at,d.created_at) AS "updatedAt",d.priority AS priority
FROM knowledge_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id JOIN knowledge_file f ON f.id=d.file_id
WHERE d.review_state IN ('PUBLISHED','APPROVED')
UNION ALL
SELECT b.owner_account_id,'REBUILD',j.id,b.id,b.name,'整库重建 · '||j.model,
    CASE WHEN j.paused THEN 'PAUSED' WHEN j.error='用户已取消' THEN 'CANCELLED' ELSE j.status END,
    NULL,j.processed,j.total,j.error,j.updated_at,j.priority FROM knowledge_rebuild j JOIN knowledge_base b ON b.id=j.knowledge_base_id;
