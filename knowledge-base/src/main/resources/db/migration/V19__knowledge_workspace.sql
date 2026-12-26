-- 逻辑文件保留稳定的 id，历史版本使用各自的不可变存储键。
ALTER TABLE knowledge_file
    ADD COLUMN object_id UUID,
    ADD COLUMN sha256 TEXT,
    ADD COLUMN folder TEXT NOT NULL DEFAULT '',
    ADD COLUMN tag_list TEXT NOT NULL DEFAULT '',
    ADD COLUMN tags TEXT[] GENERATED ALWAYS AS (string_to_array(tag_list, ',')) STORED,
    ADD COLUMN current_version INTEGER NOT NULL DEFAULT 1;
CREATE INDEX knowledge_file_digest_idx ON knowledge_file(owner_account_id, sha256);
CREATE INDEX knowledge_file_tags_idx ON knowledge_file USING gin(tags);
CREATE TABLE knowledge_file_version (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    file_id UUID NOT NULL REFERENCES knowledge_file(id) ON DELETE CASCADE,
    version INTEGER NOT NULL,
    file_name TEXT NOT NULL,
    size_bytes BIGINT NOT NULL,
    object_id UUID NOT NULL,
    sha256 TEXT,
    storage_bucket TEXT,
    legacy_knowledge_base_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(file_id, version)
);
ALTER TABLE knowledge_document
    ADD COLUMN source_version INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN curated BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE knowledge_document_chunk ADD COLUMN disabled BOOLEAN NOT NULL DEFAULT false;
CREATE TABLE knowledge_chunk_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id UUID NOT NULL REFERENCES knowledge_document(id) ON DELETE CASCADE,
    operation TEXT NOT NULL,
    before_state JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX knowledge_history_idx ON knowledge_chunk_history(document_id,created_at DESC);
-- 新索引独立构建，完成后验证所有文档版本并原子切换。
CREATE TABLE knowledge_rebuild (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    knowledge_base_id UUID NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    revision UUID NOT NULL,
    provider TEXT NOT NULL, model TEXT NOT NULL, dimensions INT NOT NULL,
    chunk_size INT NOT NULL, chunk_overlap INT NOT NULL,
    reset_chunking BOOLEAN NOT NULL,
    total INT NOT NULL, processed INT NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'PENDING', error TEXT,
    claim_id UUID, lease_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX knowledge_rebuild_library_idx ON knowledge_rebuild(knowledge_base_id, created_at DESC);
CREATE TABLE knowledge_rebuild_item (
    job_id UUID NOT NULL REFERENCES knowledge_rebuild(id) ON DELETE CASCADE,
    document_id UUID NOT NULL REFERENCES knowledge_document(id) ON DELETE CASCADE,
    revision UUID NOT NULL,
    completed BOOLEAN NOT NULL DEFAULT false,
    PRIMARY KEY(job_id,document_id)
);
CREATE TABLE knowledge_rebuild_piece AS
    SELECT NULL::UUID AS job_id, id, document_id, chunk_index, content, heading_path, page_number, sheet_name,
           cell_range, disabled, embedding FROM knowledge_document_chunk WITH NO DATA;
ALTER TABLE knowledge_rebuild_piece
    ADD PRIMARY KEY (job_id, document_id, chunk_index),
    ADD FOREIGN KEY (job_id,document_id) REFERENCES knowledge_rebuild_item(job_id,document_id) ON DELETE CASCADE;
CREATE INDEX knowledge_document_status_idx ON knowledge_document(status, created_at DESC);
