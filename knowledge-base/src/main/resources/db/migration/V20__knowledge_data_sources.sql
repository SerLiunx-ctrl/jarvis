-- 来源只保存公开 URL 或当前账号可用的服务端连接别名，不保存凭据。
CREATE TABLE knowledge_data_source (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_account_id UUID NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    knowledge_base_id UUID REFERENCES knowledge_base(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    source_type TEXT NOT NULL CHECK (source_type IN ('WEB', 'GIT', 'S3', 'WEBDAV')),
    location TEXT NOT NULL,
    connection_name TEXT,
    interval_minutes INTEGER NOT NULL CHECK (interval_minutes = 0 OR interval_minutes BETWEEN 5 AND 43200),
    status TEXT NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','RUNNING','SUCCESS','FAILED')),
    next_run_at TIMESTAMPTZ DEFAULT now(),
    claim_id UUID,
    lease_until TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX knowledge_source_unique ON knowledge_data_source (
    owner_account_id, COALESCE(knowledge_base_id, '00000000-0000-0000-0000-000000000000'::UUID),
    source_type, COALESCE(connection_name, ''), location
);
CREATE INDEX knowledge_source_owner ON knowledge_data_source(owner_account_id, created_at DESC, id DESC);
CREATE INDEX knowledge_source_due ON knowledge_data_source(next_run_at) WHERE next_run_at IS NOT NULL;

-- 账号内按连接、地址及源文件路径复用原文件。停止同步不删除历史文件和引用。
CREATE TABLE knowledge_source_file (
    owner_account_id UUID NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    remote_key TEXT NOT NULL,
    file_id UUID NOT NULL REFERENCES knowledge_file(id) ON DELETE CASCADE,
    PRIMARY KEY (owner_account_id, remote_key)
);
CREATE INDEX knowledge_source_file_id ON knowledge_source_file(file_id);
