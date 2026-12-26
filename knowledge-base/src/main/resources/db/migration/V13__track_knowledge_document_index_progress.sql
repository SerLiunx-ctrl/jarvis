ALTER TABLE knowledge_document
    ADD COLUMN index_stage TEXT CHECK (index_stage IN ('PARSING', 'CHUNKING', 'EMBEDDING', 'PUBLISHING')),
    ADD COLUMN index_processed_chunks INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN index_total_chunks INTEGER,
    ADD COLUMN index_progress_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_knowledge_document_index_progress CHECK (
        (index_total_chunks IS NULL AND index_processed_chunks = 0)
        OR (index_total_chunks IS NOT NULL AND index_total_chunks > 0
            AND index_processed_chunks BETWEEN 0 AND index_total_chunks)
    );
