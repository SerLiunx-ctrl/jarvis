ALTER TABLE knowledge_base
    ADD COLUMN embedding_provider TEXT,
    ADD COLUMN embedding_model TEXT,
    ADD COLUMN embedding_dimensions INTEGER CHECK (embedding_dimensions BETWEEN 1 AND 16000),
    ADD COLUMN chunk_size_characters INTEGER CHECK (chunk_size_characters > 0),
    ADD COLUMN chunk_overlap_characters INTEGER CHECK (chunk_overlap_characters >= 0),
    ADD CONSTRAINT chk_knowledge_base_chunk_overlap
        CHECK (chunk_overlap_characters < chunk_size_characters);

ALTER TABLE knowledge_document
    ADD COLUMN chunk_size_characters INTEGER CHECK (chunk_size_characters > 0),
    ADD COLUMN chunk_overlap_characters INTEGER CHECK (chunk_overlap_characters >= 0),
    ADD CONSTRAINT chk_knowledge_document_chunk_overlap
        CHECK (chunk_overlap_characters < chunk_size_characters);

WITH profiles AS (
    SELECT DISTINCT knowledge_base_id, embedding_provider, embedding_model, embedding_dimensions
    FROM knowledge_document
    WHERE status = 'READY'
      AND embedding_provider IN ('ollama', 'openai-compatible')
      AND embedding_model IS NOT NULL
      AND embedding_dimensions BETWEEN 1 AND 16000
), unambiguous_profiles AS (
    SELECT knowledge_base_id, min(embedding_provider) AS embedding_provider,
           min(embedding_model) AS embedding_model, min(embedding_dimensions) AS embedding_dimensions
    FROM profiles
    GROUP BY knowledge_base_id
    HAVING count(*) = 1
)
UPDATE knowledge_base knowledge
SET embedding_provider = profile.embedding_provider,
    embedding_model = profile.embedding_model,
    embedding_dimensions = profile.embedding_dimensions
FROM unambiguous_profiles profile
WHERE knowledge.id = profile.knowledge_base_id;
