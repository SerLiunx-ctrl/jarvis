-- 审核约束作用于待发布的文档版本。替换原件不改变已发布的来源版本。
INSERT INTO sys_permission(code,name,group_name,description) VALUES
 ('kb:review','审核发布','知识库','开启审核、提交、驳回、通过和归档本人知识库中的文档。'),
 ('kb:trash','回收站','知识库','移入、恢复及清空回收站，另须具备原操作权限。'),
 ('kb:workspace','工作区偏好','知识库','搜索自己的资源并保存工作区布局。');
INSERT INTO sys_role_permission SELECT r.id,p.code FROM sys_role r CROSS JOIN sys_permission p
WHERE r.code IN ('USER','ADVANCED','DEVELOPER','SUPER_ADMIN','LEGACY')
AND p.code IN ('kb:review','kb:trash','kb:workspace');

ALTER TABLE knowledge_base ADD review_required boolean NOT NULL DEFAULT false;
ALTER TABLE knowledge_document
    ADD indexed_version int,
    ADD review_state text NOT NULL DEFAULT 'PUBLISHED' CHECK(review_state IN ('DRAFT','PENDING','APPROVED','PUBLISHED','REJECTED','ARCHIVED')),
    ADD review_note text,
    ADD approved_version int,
    ADD review_revision uuid NOT NULL DEFAULT gen_random_uuid(),
    ADD priority smallint NOT NULL DEFAULT 0 CHECK(priority BETWEEN -5 AND 5);
ALTER TABLE knowledge_rebuild ADD priority smallint NOT NULL DEFAULT 0 CHECK(priority BETWEEN -5 AND 5);

-- 正在替换的历史索引按发布时间匹配在该时刻生效的原件。
UPDATE knowledge_document d SET indexed_version=coalesce(
    (SELECT min(v.version) FROM knowledge_file_version v WHERE v.file_id=d.file_id AND v.created_at>d.indexed_at),
    d.source_version) WHERE d.indexed_at IS NOT NULL;
CREATE FUNCTION kb_review_required(p_library uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT b.review_required OR EXISTS (SELECT FROM kb_processing p WHERE p.knowledge_base_id=b.id AND p.sensitive_mode='REVIEW')
 FROM knowledge_base b WHERE b.id=p_library
$$;
CREATE FUNCTION kb_publication_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='INSERT' THEN
        IF NEW.indexed_at IS NULL AND NEW.review_state='PUBLISHED' AND kb_review_required(NEW.knowledge_base_id) THEN
            NEW.review_state:='DRAFT';
        END IF;
    ELSIF NEW.source_version<>OLD.source_version THEN
        NEW.review_state:=CASE WHEN OLD.review_state='ARCHIVED' THEN 'ARCHIVED'
            WHEN kb_review_required(NEW.knowledge_base_id) THEN 'DRAFT' ELSE 'PUBLISHED' END;
        NEW.approved_version:=NULL;
        NEW.review_note:=NULL;
        NEW.review_revision:=gen_random_uuid();
        NEW.paused:=false;
    ELSIF NEW.indexed_at IS DISTINCT FROM OLD.indexed_at AND NEW.indexed_at IS NOT NULL THEN
        IF OLD.review_state NOT IN ('PUBLISHED','APPROVED') THEN
            RAISE EXCEPTION '需先审核文档' USING ERRCODE='40001';
        END IF;
        NEW.indexed_version:=NEW.source_version;
        NEW.review_state:='PUBLISHED';
    END IF;
    IF NEW.review_state IN ('REJECTED','DRAFT','PENDING','ARCHIVED') THEN
        NEW.claim_id:=NULL;
        NEW.lease_until:=NULL;
        NEW.paused:=true;
        IF NEW.status='PROCESSING' THEN NEW.status:='PENDING'; END IF;
    END IF;
    IF TG_OP='UPDATE' AND (NEW.review_state<>OLD.review_state OR NEW.search_revision<>OLD.search_revision) THEN
        NEW.review_revision:=gen_random_uuid();
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER kb_publication BEFORE INSERT OR UPDATE ON knowledge_document
FOR EACH ROW EXECUTE FUNCTION kb_publication_guard();
CREATE OR REPLACE VIEW knowledge_effective_document AS SELECT * FROM knowledge_document
WHERE (valid_from IS NULL OR valid_from<=now()) AND (valid_until IS NULL OR valid_until>now())
AND review_state<>'ARCHIVED' AND (indexed_version IS NOT NULL OR review_state='PUBLISHED');
CREATE INDEX kb_documents_review ON knowledge_document(knowledge_base_id,review_state,created_at DESC);

CREATE TABLE kb_workspace_setting (
    owner_id uuid PRIMARY KEY REFERENCES account ON DELETE CASCADE,
    retention_days int NOT NULL DEFAULT 30 CHECK(retention_days BETWEEN 1 AND 365),
    layout jsonb NOT NULL DEFAULT '{}'
);
CREATE TABLE kb_publish_event(
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, owner_id uuid REFERENCES account ON DELETE CASCADE,
    library_id uuid NOT NULL, documents integer NOT NULL, chunks integer NOT NULL, published_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX kb_publish_recent ON kb_publish_event(owner_id,published_at);
CREATE FUNCTION kb_log_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO kb_publish_event(owner_id,library_id,documents,chunks)
        SELECT owner_account_id,id,1,coalesce(NEW.chunk_count,0) FROM knowledge_base WHERE id=NEW.knowledge_base_id;
    RETURN NULL;
END $$;
CREATE TRIGGER kb_log_publication AFTER UPDATE OF indexed_at ON knowledge_document
    FOR EACH ROW WHEN (NEW.indexed_at IS DISTINCT FROM OLD.indexed_at AND NEW.indexed_at IS NOT NULL)
    EXECUTE FUNCTION kb_log_publication();
