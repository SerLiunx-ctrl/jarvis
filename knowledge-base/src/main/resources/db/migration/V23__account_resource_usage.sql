-- 静态用量与资源变动同事务提交。每个账号每个指标一行，不为上传或模型调用长期持有用量行锁。
CREATE TABLE sys_account_usage (
    account_id uuid NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    quota_key text NOT NULL,
    used bigint NOT NULL CHECK (used >= 0),
    PRIMARY KEY (account_id, quota_key)
);

CREATE TABLE sys_quota_window (
    account_id uuid NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    quota_key text NOT NULL,
    window_unit text NOT NULL CHECK (window_unit IN ('minute', 'day')),
    window_start timestamptz NOT NULL,
    used bigint NOT NULL CHECK (used > 0),
    PRIMARY KEY (account_id, quota_key)
);

CREATE TABLE sys_upload_reservation (
    object_id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    new_file boolean NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT (clock_timestamp() + interval '30 minutes')
);
CREATE INDEX sys_upload_reservation_owner ON sys_upload_reservation(account_id, expires_at);

CREATE TABLE sys_quota_reconciliation (
    account_id uuid NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    quota_key text NOT NULL,
    previous_used bigint NOT NULL,
    actual_used bigint NOT NULL,
    corrected_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX sys_quota_reconciliation_time ON sys_quota_reconciliation(corrected_at);

CREATE VIEW sys_quota_usage AS
    SELECT account_id, quota_key, used FROM sys_account_usage
    UNION ALL
    SELECT account_id, quota_key, used FROM sys_quota_window
        WHERE window_start = date_trunc(window_unit, CURRENT_TIMESTAMP, 'UTC')
    UNION ALL
    SELECT account_id, 'reservedStorageBytes', sum(size_bytes)::bigint
        FROM sys_upload_reservation WHERE expires_at > CURRENT_TIMESTAMP GROUP BY account_id
    UNION ALL
    SELECT account_id, 'reservedFiles', count(*) FROM sys_upload_reservation
        WHERE expires_at > CURRENT_TIMESTAMP AND new_file GROUP BY account_id;

-- 文件名、引用数与版本号均不是物理对象标识。恢复历史版本不会新增存储对象。
CREATE VIEW sys_file_objects AS
    SELECT owner_account_id AS account_id, id AS file_id, coalesce(object_id, id) AS object_id, size_bytes
      FROM knowledge_file
    UNION
    SELECT f.owner_account_id, f.id, v.object_id, v.size_bytes
      FROM knowledge_file_version v JOIN knowledge_file f ON v.file_id = f.id;
CREATE INDEX knowledge_file_version_object ON knowledge_file_version(file_id, object_id);

-- 删除库级联清理重建任务时已查不到父库，因此在任务中保留归属，应用无须额外填写。
ALTER TABLE knowledge_rebuild ADD COLUMN quota_account_id uuid;
UPDATE knowledge_rebuild r SET quota_account_id = b.owner_account_id
FROM knowledge_base b WHERE b.id = r.knowledge_base_id;
ALTER TABLE knowledge_rebuild ALTER COLUMN quota_account_id SET NOT NULL;
CREATE INDEX knowledge_rebuild_quota_owner ON knowledge_rebuild(quota_account_id)
    WHERE status IN ('PENDING', 'PROCESSING');

CREATE FUNCTION sys_quota_actual(p_owner uuid)
RETURNS TABLE (quota_key text, used bigint) LANGUAGE sql STABLE AS $$
    SELECT 'libraries', count(*) FROM knowledge_base WHERE owner_account_id = p_owner
    UNION ALL SELECT 'files', count(*) FROM knowledge_file WHERE owner_account_id = p_owner
    UNION ALL SELECT 'storageBytes', coalesce(sum(size_bytes), 0)::bigint
        FROM sys_file_objects WHERE account_id = p_owner
    UNION ALL SELECT 'applications', count(*) FROM knowledge_application WHERE owner_account_id = p_owner
    UNION ALL SELECT 'sources', count(*) FROM knowledge_data_source WHERE owner_account_id = p_owner
    UNION ALL SELECT 'chunks', coalesce(sum(d.chunk_count), 0)::bigint
        FROM knowledge_document d JOIN knowledge_base b ON b.id = d.knowledge_base_id
        WHERE b.owner_account_id = p_owner
    UNION ALL SELECT 'pendingTasks', count(*) + (SELECT count(*) FROM knowledge_rebuild
        WHERE quota_account_id = p_owner AND status IN ('PENDING','PROCESSING'))
        FROM knowledge_document d JOIN knowledge_base b ON b.id = d.knowledge_base_id
        WHERE b.owner_account_id = p_owner AND d.status IN ('PENDING','PROCESSING')
$$;

-- 对存量账号只回填用量，已有资源超出新上限时仍允许删除、释放以及等量更新。
INSERT INTO sys_account_usage (account_id, quota_key, used)
    SELECT a.id, q.* FROM account a CROSS JOIN LATERAL sys_quota_actual(a.id) q;

CREATE FUNCTION sys_quota_check(p_owner uuid, p_key text, p_total bigint) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    cap bigint := sys_quota_limit(p_owner, p_key);
BEGIN
    IF cap = -1 OR cap >= p_total THEN RETURN; END IF;
    RAISE EXCEPTION USING MESSAGE = '账号资源超限', ERRCODE = CASE p_key
        WHEN 'libraries' THEN 'P8101'
        WHEN 'files' THEN 'P8102'
        WHEN 'fileBytes' THEN 'P8103'
        WHEN 'storageBytes' THEN 'P8104'
        WHEN 'chunks' THEN 'P8105'
        WHEN 'pendingTasks' THEN 'P8106'
        WHEN 'applications' THEN 'P8107'
        WHEN 'sources' THEN 'P8108'
        ELSE 'P8100' END;
END;
$$;

CREATE FUNCTION sys_quota_change(p_owner uuid, p_key text, p_delta bigint) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    total bigint;
BEGIN
    IF p_delta = 0 THEN RETURN; END IF;
    IF p_delta > 0 THEN
        INSERT INTO sys_account_usage VALUES (p_owner, p_key, 0) ON CONFLICT DO NOTHING;
    END IF;
    UPDATE sys_account_usage SET used = greatest(0, used + p_delta)
        WHERE account_id = p_owner AND quota_key = p_key RETURNING used INTO total;
    IF p_delta > 0 THEN
        PERFORM sys_quota_check(p_owner, p_key, total);
    END IF;
END;
$$;

-- 仅预占阶段串行。对象落盘前提交短事务，完成时在业务事务内将预占替换为真实使用量。
CREATE FUNCTION sys_quota_reserve_file(p_owner uuid, p_object uuid, p_bytes bigint, p_new boolean)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    occupied bigint;
    files bigint;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(p_owner::text, 8104));
    PERFORM sys_quota_check(p_owner, 'fileBytes', p_bytes);
    SELECT coalesce(sum(used) FILTER (WHERE quota_key IN ('storageBytes', 'reservedStorageBytes')), 0),
           coalesce(sum(used) FILTER (WHERE quota_key IN ('files', 'reservedFiles')), 0)
        INTO occupied, files FROM sys_quota_usage WHERE account_id = p_owner;
    IF p_new THEN PERFORM sys_quota_check(p_owner, 'files', files + 1); END IF;
    PERFORM sys_quota_check(p_owner, 'storageBytes', occupied + p_bytes);
    INSERT INTO sys_upload_reservation(object_id, account_id, size_bytes, new_file)
        VALUES (p_object, p_owner, p_bytes, p_new);
END;
$$;

CREATE FUNCTION sys_quota_owned_resource() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM sys_quota_change(NEW.owner_account_id, TG_ARGV[0], 1);
    ELSE
        PERFORM sys_quota_change(OLD.owner_account_id, TG_ARGV[0], -1);
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER quota_library AFTER INSERT OR DELETE ON knowledge_base
    FOR EACH ROW EXECUTE FUNCTION sys_quota_owned_resource('libraries');
CREATE TRIGGER quota_application AFTER INSERT OR DELETE ON knowledge_application
    FOR EACH ROW EXECUTE FUNCTION sys_quota_owned_resource('applications');
CREATE TRIGGER quota_source AFTER INSERT OR DELETE ON knowledge_data_source
    FOR EACH ROW EXECUTE FUNCTION sys_quota_owned_resource('sources');

-- 先归档旧版本，再切换当前对象。历史版本与当前对象重合时不重复扣费。
CREATE FUNCTION sys_quota_file() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    object_key uuid;
    released bigint;
BEGIN
    IF TG_OP = 'DELETE' THEN
        SELECT sum(size_bytes) INTO released FROM sys_file_objects WHERE file_id = OLD.id;
        PERFORM sys_quota_change(OLD.owner_account_id, 'files', -1);
        PERFORM sys_quota_change(OLD.owner_account_id, 'storageBytes', -released);
        RETURN OLD;
    END IF;
    object_key := coalesce(NEW.object_id, NEW.id);
    IF TG_OP = 'INSERT' THEN
        PERFORM sys_quota_change(NEW.owner_account_id, 'files', 1);
    ELSIF object_key = coalesce(OLD.object_id, OLD.id) AND NEW.size_bytes = OLD.size_bytes THEN
        RETURN NEW;
    ELSIF NOT EXISTS (SELECT 1 FROM knowledge_file_version WHERE file_id = OLD.id
                         AND object_id = coalesce(OLD.object_id, OLD.id)) THEN
        PERFORM sys_quota_change(OLD.owner_account_id, 'storageBytes', -OLD.size_bytes);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM knowledge_file_version WHERE file_id = NEW.id AND object_id = object_key) THEN
        PERFORM sys_quota_check(NEW.owner_account_id, 'fileBytes', NEW.size_bytes);
        PERFORM sys_quota_change(NEW.owner_account_id, 'storageBytes', NEW.size_bytes);
    END IF;
    DELETE FROM sys_upload_reservation WHERE object_id = object_key AND account_id = NEW.owner_account_id;
    RETURN NEW;
END;
$$;
CREATE TRIGGER quota_file BEFORE INSERT OR DELETE OR UPDATE OF object_id, size_bytes ON knowledge_file
    FOR EACH ROW EXECUTE FUNCTION sys_quota_file();

-- 历史版本独立导入与清理也要计量，原件级联删除已在原件触发器中合计释放。
CREATE FUNCTION sys_quota_history() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    archive knowledge_file_version;
    owner_id uuid;
BEGIN
    archive := CASE WHEN TG_OP = 'INSERT' THEN NEW ELSE OLD END;
    SELECT owner_account_id INTO owner_id FROM knowledge_file
        WHERE id = archive.file_id AND coalesce(object_id, id) <> archive.object_id;
    IF owner_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM knowledge_file_version
          WHERE file_id = archive.file_id AND object_id = archive.object_id AND id <> archive.id) THEN
        IF TG_OP = 'INSERT' THEN PERFORM sys_quota_check(owner_id, 'fileBytes', archive.size_bytes); END IF;
        PERFORM sys_quota_change(owner_id, 'storageBytes',
            CASE WHEN TG_OP = 'INSERT' THEN archive.size_bytes ELSE -archive.size_bytes END);
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER quota_file_history AFTER INSERT OR DELETE ON knowledge_file_version
    FOR EACH ROW EXECUTE FUNCTION sys_quota_history();

-- 按账号统计待处理和运行中的任务。租约续期、领取或自动重试不重复扣费。
CREATE FUNCTION sys_quota_jobs() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    owner_id uuid;
    active_change int := 0;
    chunk_change bigint := 0;
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.status IN ('PENDING', 'PROCESSING') THEN active_change := -1; END IF;
    IF TG_OP <> 'DELETE' AND NEW.status IN ('PENDING', 'PROCESSING') THEN active_change := active_change + 1; END IF;
    IF TG_TABLE_NAME = 'knowledge_rebuild' THEN
        IF TG_OP = 'INSERT' THEN
            SELECT owner_account_id INTO NEW.quota_account_id FROM knowledge_base WHERE id = NEW.knowledge_base_id;
        END IF;
        owner_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.quota_account_id ELSE NEW.quota_account_id END;
    ELSE
        -- 整库更新切片数按整条语句的净变化扣减，避免新旧索引切换期间的瞬时超限。
        IF TG_OP = 'DELETE' THEN chunk_change := -coalesce(OLD.chunk_count, 0);
        ELSIF TG_OP = 'INSERT' THEN chunk_change := coalesce(NEW.chunk_count, 0); END IF;
        IF active_change <> 0 OR chunk_change <> 0 THEN
            SELECT owner_account_id INTO owner_id FROM knowledge_file
                WHERE id = CASE WHEN TG_OP = 'DELETE' THEN OLD.file_id ELSE NEW.file_id END;
        END IF;
    END IF;
    PERFORM sys_quota_change(owner_id, 'pendingTasks', active_change);
    PERFORM sys_quota_change(owner_id, 'chunks', chunk_change);
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER quota_document_jobs AFTER INSERT OR DELETE OR UPDATE OF status ON knowledge_document
    FOR EACH ROW EXECUTE FUNCTION sys_quota_jobs();
CREATE TRIGGER quota_rebuild_jobs BEFORE INSERT OR DELETE OR UPDATE OF status ON knowledge_rebuild
    FOR EACH ROW EXECUTE FUNCTION sys_quota_jobs();

CREATE FUNCTION sys_quota_published_chunks() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    difference record;
BEGIN
    FOR difference IN
        SELECT f.owner_account_id, sum(coalesce(n.chunk_count, 0) - coalesce(o.chunk_count, 0)) AS delta
        FROM current_docs n JOIN previous_docs o ON o.id = n.id JOIN knowledge_file f ON f.id = n.file_id
        WHERE n.chunk_count IS DISTINCT FROM o.chunk_count
        GROUP BY f.owner_account_id ORDER BY f.owner_account_id
    LOOP
        PERFORM sys_quota_change(difference.owner_account_id, 'chunks', difference.delta);
    END LOOP;
    RETURN NULL;
END;
$$;
CREATE TRIGGER quota_published_chunks AFTER UPDATE ON knowledge_document
    REFERENCING OLD TABLE AS previous_docs NEW TABLE AS current_docs
    FOR EACH STATEMENT EXECUTE FUNCTION sys_quota_published_chunks();

-- 每个账号单独一笔短事务。先锁住账号台账行，再读取业务表，防止覆盖并发已提交的增减。
CREATE FUNCTION sys_quota_reconcile(p_owner uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM account WHERE id = p_owner) THEN RETURN; END IF;
    INSERT INTO sys_account_usage
        SELECT p_owner, k, 0 FROM unnest(ARRAY['libraries','applications','files','storageBytes',
            'pendingTasks','chunks','sources']) k ON CONFLICT DO NOTHING;
    PERFORM 1 FROM sys_account_usage WHERE account_id = p_owner FOR UPDATE NOWAIT;
    WITH corrected AS (
        UPDATE sys_account_usage u SET used = a.used
        FROM sys_quota_actual(p_owner) a, sys_account_usage previous
        WHERE u.account_id = p_owner AND u.quota_key = a.quota_key AND u.used <> a.used
          AND previous.account_id = p_owner AND previous.quota_key = a.quota_key
        RETURNING u.quota_key, previous.used AS before_used, u.used AS after_used
    ) INSERT INTO sys_quota_reconciliation(account_id, quota_key, previous_used, actual_used)
        SELECT p_owner, quota_key, before_used, after_used FROM corrected;
EXCEPTION WHEN lock_not_available THEN
    -- 当前有资源写入，留待下次对账。
    RETURN;
END;
$$;
