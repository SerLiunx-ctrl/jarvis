INSERT INTO sys_permission(code,name,group_name,description)
VALUES ('kb:tuning','检索调优','知识库','维护本库术语、检索干预规则与自动评测配置。');
INSERT INTO sys_role_permission(role_id,permission)
SELECT id,'kb:tuning' FROM sys_role WHERE code IN ('USER','ADVANCED','DEVELOPER','SUPER_ADMIN','LEGACY');

CREATE TABLE knowledge_search_rule (
    id uuid PRIMARY KEY,
    knowledge_base_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    kind text NOT NULL CHECK(kind IN ('SYNONYM','PIN','DEMOTE','HIDE')),
    phrase text NOT NULL CHECK(char_length(phrase) BETWEEN 1 AND 120),
    aliases text NOT NULL DEFAULT '',
    document_id uuid REFERENCES knowledge_document ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((kind='SYNONYM')=(document_id IS NULL))
);
CREATE INDEX knowledge_rule_library ON knowledge_search_rule(knowledge_base_id,updated_at DESC,id);
CREATE INDEX knowledge_rule_document ON knowledge_search_rule(document_id);

-- 每库订阅一份评测集。状态与上次完成时的实际检索快照同时提交，防止并行执行覆盖结果。
CREATE TABLE knowledge_search_monitor (
    knowledge_base_id uuid PRIMARY KEY REFERENCES knowledge_base ON DELETE CASCADE,
    evaluation_id uuid NOT NULL REFERENCES knowledge_search_evaluation ON DELETE CASCADE,
    tolerance double precision NOT NULL CHECK(tolerance BETWEEN 0 AND 1),
    state text NOT NULL DEFAULT 'PENDING',
    baseline uuid REFERENCES knowledge_search_run ON DELETE SET NULL,
    latest uuid REFERENCES knowledge_search_run ON DELETE SET NULL,
    snapshot text,
    message text,
    checked_at timestamptz,
    next_check timestamptz NOT NULL DEFAULT now(),
    lease uuid,
    lease_until timestamptz
);
CREATE INDEX knowledge_monitor_queue ON knowledge_search_monitor(next_check);
CREATE INDEX knowledge_monitor_evaluation ON knowledge_search_monitor(evaluation_id);

-- 题集编辑后，旧报告仍可查看，但不再将不同的题目混在一起比较。
CREATE FUNCTION knowledge_monitor_reset() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE knowledge_search_monitor SET baseline=null,latest=null,checked_at=null,state='PENDING',
        snapshot=null,next_check=now(),message=null,lease=null,lease_until=null
    WHERE evaluation_id=NEW.id;
    RETURN NULL;
END $$;
CREATE TRIGGER knowledge_monitor_dataset AFTER UPDATE OF samples ON knowledge_search_evaluation
    FOR EACH ROW EXECUTE FUNCTION knowledge_monitor_reset();
