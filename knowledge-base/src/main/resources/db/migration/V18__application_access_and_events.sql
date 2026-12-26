-- 已有应用与旧版授权沿用全量能力。使用 policy 创建的应用默认关闭建库。
ALTER TABLE knowledge_application
    ADD COLUMN allow_create BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN requests_per_minute INTEGER NOT NULL DEFAULT 0 CHECK (requests_per_minute >= 0),
    ADD COLUMN daily_quota INTEGER NOT NULL DEFAULT 0 CHECK (daily_quota >= 0),
    ADD COLUMN key_expires_at TIMESTAMPTZ;

ALTER TABLE knowledge_application_grant
    ADD COLUMN permissions INTEGER NOT NULL DEFAULT 31 CHECK (permissions BETWEEN 1 AND 31);

CREATE TABLE knowledge_application_usage (
    application_id UUID PRIMARY KEY REFERENCES knowledge_application ON DELETE CASCADE,
    minute_start TIMESTAMPTZ NOT NULL,
    minute_count BIGINT NOT NULL,
    day_start TIMESTAMPTZ NOT NULL,
    day_count BIGINT NOT NULL
);

CREATE TABLE knowledge_application_call (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_account_id UUID NOT NULL REFERENCES account ON DELETE CASCADE,
    application_id UUID NOT NULL,
    knowledge_base_ids UUID[] NOT NULL,
    operation TEXT NOT NULL,
    http_status INTEGER NOT NULL,
    success BOOLEAN NOT NULL,
    elapsed_ms BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_app_call_owner ON knowledge_application_call (owner_account_id, created_at DESC, id DESC);
CREATE INDEX idx_app_call_app ON knowledge_application_call (application_id, created_at DESC, id DESC);
CREATE INDEX idx_app_call_bases ON knowledge_application_call USING gin (knowledge_base_ids);
CREATE INDEX idx_app_call_date ON knowledge_application_call (created_at);

CREATE TABLE knowledge_application_upload (
    application_id UUID NOT NULL REFERENCES knowledge_application ON DELETE CASCADE,
    knowledge_base_id UUID NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    idempotency_key TEXT NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 128),
    request_hash BYTEA NOT NULL,
    document_id UUID NOT NULL REFERENCES knowledge_document ON DELETE CASCADE,
    PRIMARY KEY (application_id, knowledge_base_id, idempotency_key)
);
CREATE INDEX idx_app_upload_document ON knowledge_application_upload (document_id);

CREATE TABLE knowledge_application_webhook (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    application_id UUID UNIQUE NOT NULL REFERENCES knowledge_application ON DELETE CASCADE,
    url TEXT NOT NULL,
    events TEXT[] NOT NULL
);

CREATE TABLE knowledge_application_delivery (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    subscription_id UUID NOT NULL REFERENCES knowledge_application_webhook ON DELETE CASCADE,
    knowledge_base_id UUID NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    document_id UUID,
    event TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    attempts INTEGER NOT NULL DEFAULT 0,
    claim_id UUID,
    next_attempt_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    last_attempt_at TIMESTAMPTZ,
    delivered BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_app_delivery_due ON knowledge_application_delivery (next_attempt_at) WHERE next_attempt_at IS NOT NULL;
CREATE INDEX idx_app_delivery_subscription ON knowledge_application_delivery (subscription_id);
CREATE INDEX idx_app_delivery_base ON knowledge_application_delivery (knowledge_base_id);

-- 事件与业务修改在同一事务内提交。发送前再次校验应用、订阅、逐库权限及开放状态。
CREATE FUNCTION enqueue_application_event(base_id UUID, doc_id UUID, event_type TEXT)
RETURNS VOID LANGUAGE SQL AS $$
    INSERT INTO knowledge_application_delivery (subscription_id, knowledge_base_id, document_id, event)
    SELECT hook.id, kb.id, doc_id, event_type
      FROM knowledge_base kb
      JOIN knowledge_application_grant g ON g.knowledge_base_id = kb.id
      JOIN knowledge_application app ON app.id = g.application_id AND app.owner_account_id = kb.owner_account_id
      JOIN knowledge_application_webhook hook ON hook.application_id = app.id
     WHERE kb.id = base_id AND kb.enabled AND app.enabled AND (g.permissions & 2) = 2
       AND (app.key_expires_at IS NULL OR app.key_expires_at > CURRENT_TIMESTAMP)
       AND event_type = ANY(hook.events)
$$;

CREATE FUNCTION notify_application_document() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' OR NEW.file_name IS DISTINCT FROM OLD.file_name
       OR NEW.file_id IS DISTINCT FROM OLD.file_id
       OR to_jsonb(NEW)->'source_version' IS DISTINCT FROM to_jsonb(OLD)->'source_version' THEN
        PERFORM enqueue_application_event(NEW.knowledge_base_id, NEW.id, 'DOCUMENT_UPDATED');
    END IF;
    IF NEW.status = 'READY' AND (TG_OP = 'INSERT' OR NEW.status IS DISTINCT FROM OLD.status
                                OR NEW.indexed_at IS DISTINCT FROM OLD.indexed_at) THEN
        PERFORM enqueue_application_event(NEW.knowledge_base_id, NEW.id, 'INDEX_COMPLETED');
    ELSIF NEW.status = 'FAILED' AND (TG_OP = 'INSERT' OR NEW.status IS DISTINCT FROM OLD.status) THEN
        PERFORM enqueue_application_event(NEW.knowledge_base_id, NEW.id, 'INDEX_FAILED');
    END IF;
    RETURN NULL;
END
$$;

CREATE TRIGGER knowledge_document_notify_applications AFTER INSERT OR UPDATE ON knowledge_document
    FOR EACH ROW EXECUTE FUNCTION notify_application_document();
