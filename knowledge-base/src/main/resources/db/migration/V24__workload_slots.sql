-- 任务表中的有效租约即为在用名额，任务完成、删除或租约失效后立即释放。
CREATE TABLE sys_index_dispatch (
    account_id uuid PRIMARY KEY REFERENCES account ON DELETE CASCADE,
    dispatched_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE sys_manual_embedding (
    id uuid PRIMARY KEY, account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    lease_until timestamptz NOT NULL
);
CREATE VIEW sys_index_occupancy AS
SELECT b.owner_account_id account_id, d.lease_until
FROM knowledge_document d JOIN knowledge_base b ON b.id=d.knowledge_base_id
WHERE d.status='PROCESSING' AND d.claim_id IS NOT NULL
UNION ALL
SELECT b.owner_account_id, j.lease_until
FROM knowledge_rebuild j JOIN knowledge_base b ON b.id=j.knowledge_base_id
WHERE j.status='PROCESSING' AND j.claim_id IS NOT NULL
UNION ALL
SELECT account_id, lease_until FROM sys_manual_embedding;
CREATE INDEX sys_live_documents ON knowledge_document(lease_until,knowledge_base_id) WHERE status='PROCESSING';
CREATE TABLE sys_index_lock (singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton));
INSERT INTO sys_index_lock DEFAULT VALUES;
