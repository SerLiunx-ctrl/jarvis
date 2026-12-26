-- 应用额外权限与账号权限同时检查。主密钥仍沿用原始摘要和轮换行为。
INSERT INTO sys_permission(code,name,group_name,description) VALUES
 ('open:changes','获取文档变更','开放接口','按知识库游标读取文档变更，仍需逐库查看文档权限。'),
 ('open:health','检查服务状态','开放接口','查看已授权知识库的索引及检索依赖状态。'),
 ('open:document:import','批量导入文档','开放接口','一次提交多份文件，异步索引并查询本应用导入批次。');
INSERT INTO sys_role_permission(role_id,permission)
 SELECT r.id,p.code FROM sys_role r CROSS JOIN sys_permission p
 WHERE r.code IN ('DEVELOPER','SUPER_ADMIN','LEGACY')
   AND p.code IN ('open:changes','open:health','open:document:import');

ALTER TABLE knowledge_application ADD COLUMN allowed_networks inet[] NOT NULL DEFAULT '{}',
    ADD COLUMN app_strategy jsonb;
CREATE TABLE kb_app_key (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    app_id uuid NOT NULL REFERENCES knowledge_application ON DELETE CASCADE,
    name varchar(60) NOT NULL,
    digest bytea NOT NULL,
    expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX kb_app_key_name ON kb_app_key(app_id,name);
-- 缺少范围记录表示全库，显式空数组表示无文档。不依赖应用授权替换过程的先删后插。
CREATE TABLE kb_app_scope (
    app_id uuid NOT NULL REFERENCES knowledge_application ON DELETE CASCADE,
    library_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    document_ids uuid[] NOT NULL,
    PRIMARY KEY (app_id,library_id)
);
CREATE FUNCTION kb_app_visible(uuid, uuid, uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT coalesce((SELECT $3=ANY(s.document_ids) FROM kb_app_scope s WHERE s.app_id=$1 AND s.library_id=$2), true)
$$;
ALTER TABLE knowledge_application_call
    ADD COLUMN request_ids uuid[] NOT NULL DEFAULT '{}',
    ADD COLUMN stages jsonb NOT NULL DEFAULT '[]',
    ADD COLUMN credential_id uuid;
CREATE INDEX kb_app_trace_link ON knowledge_application_call USING gin(request_ids);
ALTER TABLE knowledge_application_delivery ADD COLUMN error text;

CREATE TABLE kb_app_import (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    app_id uuid NOT NULL REFERENCES knowledge_application ON DELETE CASCADE,
    library_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    document_ids uuid[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX kb_app_import_created ON kb_app_import(created_at);

-- 每个知识库以同一行的事务锁分配游标，避免并行提交时漏读较小序号。
CREATE TABLE kb_change_position (
    library_id uuid PRIMARY KEY REFERENCES knowledge_base ON DELETE CASCADE,
    position bigint NOT NULL,
    expired_through bigint NOT NULL DEFAULT 0
);
CREATE TABLE kb_document_change (
    library_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    position bigint NOT NULL,
    document_id uuid NOT NULL,
    kind text NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (library_id, position)
);
CREATE INDEX kb_change_cleanup ON kb_document_change(changed_at);
CREATE FUNCTION kb_document_changed() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    lib uuid := coalesce(NEW.knowledge_base_id,OLD.knowledge_base_id);
    n bigint;
BEGIN
    IF TG_OP='UPDATE' AND OLD.file_name IS NOT DISTINCT FROM NEW.file_name
       AND OLD.status IS NOT DISTINCT FROM NEW.status
       AND OLD.indexed_at IS NOT DISTINCT FROM NEW.indexed_at
       AND OLD.search_revision IS NOT DISTINCT FROM NEW.search_revision
       AND OLD.source_version IS NOT DISTINCT FROM NEW.source_version THEN RETURN NULL; END IF;
    IF NOT EXISTS(SELECT 1 FROM knowledge_base WHERE id=lib) THEN RETURN NULL; END IF;
    INSERT INTO kb_change_position(library_id,position) VALUES(lib,1)
      ON CONFLICT(library_id) DO UPDATE SET position=kb_change_position.position+1 RETURNING position INTO n;
    INSERT INTO kb_document_change(library_id,position,document_id,kind)
      VALUES(lib,n,coalesce(NEW.id,OLD.id),TG_OP);
    RETURN NULL;
END $$;
CREATE TRIGGER kb_change_feed AFTER INSERT OR UPDATE OR DELETE ON knowledge_document
    FOR EACH ROW EXECUTE FUNCTION kb_document_changed();
