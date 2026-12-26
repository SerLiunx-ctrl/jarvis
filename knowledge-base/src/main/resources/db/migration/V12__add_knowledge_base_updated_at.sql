ALTER TABLE knowledge_base ADD COLUMN updated_at TIMESTAMPTZ;

UPDATE knowledge_base knowledge
SET updated_at = GREATEST(knowledge.created_at, documents.created_at)
FROM (
    SELECT knowledge_base_id, MAX(created_at) AS created_at
    FROM knowledge_document
    GROUP BY knowledge_base_id
) documents
WHERE documents.knowledge_base_id = knowledge.id;

UPDATE knowledge_base SET updated_at = created_at WHERE updated_at IS NULL;

ALTER TABLE knowledge_base
    ALTER COLUMN updated_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN updated_at SET NOT NULL;

CREATE INDEX idx_knowledge_base_owner_updated_at
    ON knowledge_base (owner_account_id, updated_at DESC, id DESC);
