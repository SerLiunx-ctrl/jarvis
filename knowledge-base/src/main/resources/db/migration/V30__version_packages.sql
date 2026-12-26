-- 版本包包含原件及向量，分段存放避免一次性分配整个压缩包的内存。
CREATE TABLE kb_snapshot (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    knowledge_base_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    owner_account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    label text NOT NULL, published boolean NOT NULL DEFAULT false,
    manifest jsonb NOT NULL, size_bytes bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX kb_snapshot_library ON kb_snapshot(knowledge_base_id,created_at DESC);
CREATE UNIQUE INDEX kb_snapshot_published ON kb_snapshot(knowledge_base_id) WHERE published;
CREATE TABLE kb_snapshot_part (
    snapshot_id uuid REFERENCES kb_snapshot ON DELETE CASCADE,
    sequence_no integer, content bytea NOT NULL, PRIMARY KEY(snapshot_id,sequence_no)
);
CREATE FUNCTION kb_snapshot_usage() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='INSERT' THEN PERFORM sys_quota_change(NEW.owner_account_id,'storageBytes',NEW.size_bytes);
    ELSE PERFORM sys_quota_change(OLD.owner_account_id,'storageBytes',-OLD.size_bytes); END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER kb_snapshot_ledger AFTER INSERT OR DELETE ON kb_snapshot
    FOR EACH ROW EXECUTE FUNCTION kb_snapshot_usage();
ALTER FUNCTION sys_quota_actual(uuid) RENAME TO sys_quota_before_snapshots;
CREATE FUNCTION sys_quota_actual(p_owner uuid) RETURNS TABLE (quota_key text, used bigint) LANGUAGE sql STABLE AS $$
    SELECT t.quota_key,t.used+CASE WHEN t.quota_key='storageBytes' THEN
        (SELECT coalesce(sum(size_bytes),0)::bigint FROM kb_snapshot WHERE owner_account_id=p_owner)
        ELSE 0 END FROM sys_quota_before_snapshots(p_owner) t
$$;
