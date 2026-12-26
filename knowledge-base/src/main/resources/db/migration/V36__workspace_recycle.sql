-- 资源从在线表移出，保留原始标识。归档数据不参与检索、分享和定时领取。
CREATE TABLE kb_trash (
    id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    kind text NOT NULL CHECK(kind IN ('FILE','LIBRARY','DOCUMENT')),
    target_id uuid NOT NULL, name text NOT NULL,
    charged boolean NOT NULL DEFAULT true, bytes bigint NOT NULL DEFAULT 0, created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL, UNIQUE(owner_id,kind,target_id)
);
CREATE INDEX kb_trash_due ON kb_trash(expires_at);
CREATE INDEX kb_trash_list ON kb_trash(owner_id,created_at DESC);
CREATE TABLE kb_trash_record (
    entry_id uuid NOT NULL REFERENCES kb_trash ON DELETE CASCADE,
    relation_name text NOT NULL, body jsonb NOT NULL
);
CREATE INDEX kb_trash_resources ON kb_trash_record(entry_id,relation_name);
CREATE INDEX kb_trash_dep ON kb_trash_record((body->>'file_id')) WHERE relation_name='knowledge_document';
CREATE TABLE kb_trash_part (
    entry_id uuid NOT NULL REFERENCES kb_trash ON DELETE CASCADE,
    snapshot_id uuid NOT NULL, sequence_no int NOT NULL, content bytea NOT NULL,
    PRIMARY KEY(entry_id,snapshot_id,sequence_no)
);
ALTER FUNCTION sys_quota_actual(uuid) RENAME TO sys_quota_before_trash;
CREATE FUNCTION sys_quota_actual(p_owner uuid) RETURNS TABLE (quota_key text, used bigint) LANGUAGE sql STABLE AS $$
    SELECT t.quota_key,t.used+CASE WHEN t.quota_key='storageBytes' THEN
         (SELECT coalesce(sum(bytes),0)::bigint FROM kb_trash WHERE owner_id=p_owner)
         WHEN t.quota_key='files' THEN (SELECT count(*) FROM kb_trash WHERE owner_id=p_owner AND kind='FILE')
         ELSE 0 END FROM sys_quota_before_trash(p_owner) t
$$;
-- 批量回收时只转移存储占用，不因已下调配额而禁止释放资源。
CREATE FUNCTION kb_trash_quota() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'INSERT' THEN
        IF NOT OLD.charged THEN RETURN NULL; END IF;
        PERFORM sys_quota_change(OLD.owner_id,'storageBytes',-OLD.bytes);
        IF OLD.kind='FILE' THEN PERFORM sys_quota_change(OLD.owner_id,'files',-1); END IF;
    ELSE
        INSERT INTO sys_account_usage(account_id,quota_key,used)
            VALUES (NEW.owner_id,'storageBytes',NEW.bytes),(NEW.owner_id,'files',(NEW.kind='FILE')::int)
            ON CONFLICT(account_id,quota_key) DO UPDATE SET used=sys_account_usage.used+excluded.used;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER kb_trash_account AFTER INSERT OR DELETE OR UPDATE OF charged ON kb_trash FOR EACH ROW EXECUTE FUNCTION kb_trash_quota();
CREATE TABLE kb_object_check(
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), owner_id uuid REFERENCES account ON DELETE CASCADE,
    object_id uuid NOT NULL, bucket text, legacy_id uuid, issue text NOT NULL,
    detected_at timestamptz NOT NULL DEFAULT now(), file_name text,
    UNIQUE(owner_id,object_id,issue)
);
CREATE INDEX kb_object_checks ON kb_object_check(owner_id,detected_at DESC);
