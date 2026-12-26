ALTER TABLE knowledge_document
    ADD COLUMN embedding_input_version SMALLINT NOT NULL DEFAULT 1
        CHECK (embedding_input_version IN (1, 2));

UPDATE knowledge_document
SET embedding_input_version = 2
WHERE status = 'PENDING';
