CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;

ALTER TABLE knowledge_document
    ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    ADD COLUMN next_attempt_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN claim_id UUID,
    ADD COLUMN lease_until TIMESTAMPTZ,
    ADD COLUMN last_error TEXT,
    ADD COLUMN indexed_at TIMESTAMPTZ,
    ADD COLUMN chunk_count INTEGER CHECK (chunk_count >= 0),
    ADD COLUMN embedding_provider TEXT,
    ADD COLUMN embedding_model TEXT,
    ADD COLUMN embedding_dimensions INTEGER CHECK (embedding_dimensions > 0);

CREATE INDEX idx_knowledge_document_pending_index
    ON knowledge_document (next_attempt_at, created_at, id)
    WHERE status = 'PENDING';

CREATE INDEX idx_knowledge_document_processing_index
    ON knowledge_document (lease_until)
    WHERE status = 'PROCESSING';

CREATE TABLE knowledge_document_chunk (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    document_id UUID NOT NULL,
    chunk_index INTEGER NOT NULL CHECK (chunk_index >= 0),
    content TEXT NOT NULL,
    heading_path TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_knowledge_document_chunk_document
        FOREIGN KEY (document_id) REFERENCES knowledge_document (id) ON DELETE CASCADE
);

DO $migration$
DECLARE
    vector_schema TEXT;
BEGIN
    SELECT n.nspname INTO STRICT vector_schema
    FROM pg_extension e
    JOIN pg_namespace n ON n.oid = e.extnamespace
    WHERE e.extname = 'vector';

    EXECUTE format(
        'ALTER TABLE knowledge_document_chunk ADD COLUMN embedding %I.vector NOT NULL',
        vector_schema
    );
END
$migration$;

CREATE INDEX idx_knowledge_document_chunk_document_position
    ON knowledge_document_chunk (document_id, chunk_index);
