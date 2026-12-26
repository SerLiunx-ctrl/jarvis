INSERT INTO sys_permission(code,name,group_name,description) VALUES
    ('open:agent:context','组装检索上下文','开放接口 · Agent','允许应用在授权范围内组装检索上下文。'),
    ('open:agent:route','自动选择知识库','开放接口 · Agent','允许应用在授权范围内自动选择知识库。'),
    ('open:agent:related','推荐相关问题','开放接口 · Agent','允许应用在授权范围内推荐相关问题。'),
    ('open:agent:citation','精确定位切片','开放接口 · Agent','允许应用在授权范围内精确定位切片。'),
    ('open:agent:summary','生成知识摘要','开放接口 · Agent','允许应用在授权范围内生成知识摘要。'),
    ('open:agent:feedback','提交检索反馈','开放接口 · Agent','允许应用在授权范围内提交检索反馈。'),
    ('open:agent:tasks','管理异步任务','开放接口 · Agent','允许应用在授权范围内管理异步任务。'),
    ('kb:assistant','知识助手','知识库','组装上下文、生成摘要、推荐问题及记录反馈。'),
    ('kb:versions','版本管理','知识库','创建快照、对比、发布、回滚和删除版本。'),
    ('kb:transfer','导入与导出','知识库','在自有知识库之间迁移原件、配置和切片。'),
    ('kb:tasks','任务中心','知识库','查看和控制本人发起的索引任务。');
INSERT INTO sys_role_permission
SELECT r.id,p.code FROM sys_role r CROSS JOIN sys_permission p
WHERE (r.code IN ('USER','ADVANCED','DEVELOPER','SUPER_ADMIN','LEGACY')
       AND p.code IN ('kb:assistant','kb:versions','kb:transfer','kb:tasks'))
   OR (r.code IN ('DEVELOPER','SUPER_ADMIN','LEGACY') AND p.code LIKE 'open:agent:%');

ALTER TABLE knowledge_document ADD COLUMN paused boolean NOT NULL DEFAULT false;
ALTER TABLE knowledge_rebuild ADD COLUMN paused boolean NOT NULL DEFAULT false;
CREATE TABLE kb_agent_feedback (
    account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    application_id uuid REFERENCES knowledge_application ON DELETE CASCADE,
    request_id uuid NOT NULL, chunk_id uuid NOT NULL REFERENCES knowledge_document_chunk ON DELETE CASCADE,
    verdict text, note text, created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(request_id,chunk_id)
);
CREATE INDEX kb_agent_feedback_owner ON kb_agent_feedback(account_id,created_at DESC);
CREATE TABLE kb_agent_job (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    application_id uuid REFERENCES knowledge_application ON DELETE CASCADE,
    operation text NOT NULL CHECK(operation IN ('context','summary','related','route')),
    payload jsonb NOT NULL, state text NOT NULL DEFAULT 'PENDING',
    result jsonb, revision text, error text, lease_until timestamptz, claim_id uuid, attempts int DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX kb_agent_job_owner ON kb_agent_job(account_id,created_at DESC);
CREATE INDEX kb_agent_job_state ON kb_agent_job(state,created_at);

CREATE FUNCTION kb_agent_usage() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    delta int := 0;
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.state IN ('PROCESSING','PENDING','PAUSED') THEN delta := -1; END IF;
    IF TG_OP <> 'DELETE' AND NEW.state IN ('PROCESSING','PENDING','PAUSED') THEN delta := delta+1; END IF;
    IF delta<>0 THEN PERFORM sys_quota_change(coalesce(NEW.account_id,OLD.account_id),'pendingTasks',delta); END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER kb_agent_ledger AFTER INSERT OR DELETE OR UPDATE OF state ON kb_agent_job
    FOR EACH ROW EXECUTE FUNCTION kb_agent_usage();
ALTER FUNCTION sys_quota_actual(uuid) RENAME TO sys_quota_before_jobs;
CREATE FUNCTION sys_quota_actual(p_owner uuid) RETURNS TABLE (quota_key text, used bigint) LANGUAGE sql STABLE AS $$
    SELECT t.quota_key,t.used+CASE WHEN t.quota_key='pendingTasks' THEN
        (SELECT count(*) FROM kb_agent_job WHERE account_id=p_owner AND state IN ('PENDING','PROCESSING','PAUSED'))
        ELSE 0 END FROM sys_quota_before_jobs(p_owner) t
$$;

CREATE TABLE kb_notice_read (
    account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE, notice_id text NOT NULL,
    read_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(account_id,notice_id)
);
