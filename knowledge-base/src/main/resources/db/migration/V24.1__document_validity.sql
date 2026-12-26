ALTER TABLE knowledge_document
    ADD COLUMN valid_from timestamptz,
    ADD COLUMN valid_until timestamptz,
    ADD COLUMN metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    ADD CONSTRAINT knowledge_document_interval CHECK (valid_from IS NULL OR valid_until IS NULL OR valid_from<valid_until);
CREATE INDEX knowledge_document_metadata_gin ON knowledge_document USING gin(metadata jsonb_path_ops);
CREATE VIEW knowledge_effective_document AS
SELECT * FROM knowledge_document
WHERE (valid_from IS NULL OR valid_from<=now()) AND (valid_until IS NULL OR valid_until>now());
