CREATE VIEW kb_work_item AS
SELECT b.owner_account_id AS owner,'DOCUMENT' AS kind, d.id AS id,b.id AS "knowledgeBaseId",
    b.name AS library, f.file_name AS name, CASE WHEN d.paused THEN 'PAUSED'
      WHEN d.status='FAILED' AND d.last_error='用户已取消' THEN 'CANCELLED' ELSE d.status END AS state,
    d.index_stage AS stage,d.index_processed_chunks AS processed,d.index_total_chunks AS total,
    d.last_error AS error,coalesce(d.index_progress_at,d.created_at) AS "updatedAt"
FROM knowledge_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id JOIN knowledge_file f ON f.id=d.file_id
UNION ALL
SELECT b.owner_account_id,'REBUILD',j.id,b.id,b.name,'整库重建 · '||j.model,
    CASE WHEN j.paused THEN 'PAUSED' WHEN j.error='用户已取消' THEN 'CANCELLED' ELSE j.status END,
    NULL,j.processed,j.total,j.error,j.updated_at FROM knowledge_rebuild j JOIN knowledge_base b ON b.id=j.knowledge_base_id
UNION ALL
SELECT account_id,'AGENT',id,NULL,NULL,CASE operation WHEN 'context' THEN '上下文组装' WHEN 'summary' THEN '摘要生成'
    WHEN 'route' THEN '自动选库' ELSE '相关问题' END,state,NULL,NULL,NULL,error,updated_at FROM kb_agent_job
WHERE application_id IS NULL;

CREATE VIEW kb_notice AS
SELECT owner,kind||id::text||"updatedAt"::text AS id,'任务失败' AS category,name||' · '||coalesce(error,'请检查任务') AS message,
       "updatedAt" AS at FROM kb_work_item WHERE state='FAILED'
UNION ALL SELECT owner_account_id,'sync'||id::text||finished_at::text,'同步失败',name||' · '||coalesce(message,'请检查数据源'),finished_at
       FROM knowledge_data_source WHERE status='FAILED' AND finished_at IS NOT NULL
UNION ALL SELECT a.id,'policy'||l.id::text,'权限变更','你的账号权限或配额已更新', l.created_at
       FROM sys_operation_log l JOIN account a ON l.target=a.id::text WHERE l.action='更新账号授权'
UNION ALL SELECT account_id,'follow'||knowledge_base_id::text||updated_at::text,'订阅更新',name||' 有新内容',updated_at
       FROM collaboration_subscription_updates
UNION ALL SELECT b.owner_account_id,'request'||r.id::text,'访问申请',u.username||' 申请访问 '||b.name,r.created_at
       FROM collaboration_request r JOIN knowledge_base b ON b.id=r.knowledge_base_id JOIN account u ON u.id=r.account_id
       WHERE r.status='PENDING'
UNION ALL SELECT r.account_id,'reviewed'||r.id::text,'申请结果',b.name||CASE WHEN r.status='APPROVED' THEN ' 已通过申请' ELSE ' 已拒绝申请' END,r.reviewed_at
       FROM collaboration_request r JOIN knowledge_base b ON b.id=r.knowledge_base_id WHERE r.status<>'PENDING'
UNION ALL SELECT q.account_id,'quota'||q.quota_key||current_date::text,'配额预警',
       CASE q.quota_key WHEN 'storageBytes' THEN '存储容量' WHEN 'files' THEN '文件数量' WHEN 'libraries' THEN '知识库数'
       WHEN 'dailySearches' THEN '每日检索' WHEN 'dailyOcrPages' THEN '每日识别' WHEN 'openDaily' THEN '每日接口调用'
       WHEN 'chunks' THEN '切片数量' WHEN 'pendingTasks' THEN '待处理任务' WHEN 'applications' THEN '应用数量'
       WHEN 'openPerMinute' THEN '每分钟接口调用' ELSE '数据源数量' END || ' 已使用 '||floor(q.used*100.0/lim.cap)::text||'%',current_date::timestamptz
       FROM sys_quota_usage q CROSS JOIN LATERAL (SELECT sys_quota_limit(q.account_id,q.quota_key) AS cap) lim
       WHERE lim.cap>0 AND q.used>=0.8*lim.cap;
