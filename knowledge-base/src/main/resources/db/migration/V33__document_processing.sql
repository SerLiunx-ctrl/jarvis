-- 解析策略独立于模型连接，模板仅保存规则，不保存原件或密钥。
INSERT INTO sys_permission(code,name,group_name,description) VALUES
 ('kb:processing','解析流水线','知识库','管理知识库的清洗、脱敏、结构解析规则及个人模板。'),
 ('document:archive-upload','ZIP 批量导入','文档','校验压缩包后批量添加文档并保留目录。'),
 ('document:correct','校正解析正文','文档','在原件不变的情况下校正本库文档解析正文并重建索引。');
INSERT INTO sys_role_permission SELECT r.id,p.code FROM sys_role r CROSS JOIN sys_permission p
WHERE r.code IN ('USER','ADVANCED','DEVELOPER','SUPER_ADMIN','LEGACY')
AND p.code IN ('kb:processing','document:archive-upload','document:correct');

CREATE TABLE kb_processing (
 knowledge_base_id uuid PRIMARY KEY REFERENCES knowledge_base ON DELETE CASCADE,
 sensitive_mode text NOT NULL CHECK (sensitive_mode IN ('WARN','MASK','BLOCK','REVIEW')),
 rules jsonb NOT NULL,
 revision uuid NOT NULL DEFAULT gen_random_uuid()
);
CREATE TABLE kb_processing_template (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 owner_account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
 name text NOT NULL,
 rules jsonb NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX kb_processing_template_owner ON kb_processing_template(owner_account_id,created_at DESC,id);
CREATE TABLE kb_processing_result (
 document_id uuid PRIMARY KEY REFERENCES knowledge_document ON DELETE CASCADE,
 source_version int NOT NULL,
 correction text,
 findings jsonb NOT NULL DEFAULT '{}',
 scanned_at timestamptz
);
CREATE FUNCTION kb_clear_processing() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.source_version IS DISTINCT FROM OLD.source_version THEN
    DELETE FROM kb_processing_result WHERE document_id=NEW.id;
  END IF;
  RETURN NULL;
END $$;
CREATE TRIGGER kb_clear_old_processing AFTER UPDATE OF source_version ON knowledge_document
    FOR EACH ROW EXECUTE FUNCTION kb_clear_processing();
