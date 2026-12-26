-- 图像外观特征只对应一个已发布文档版本。用独立列存放，避免混入文字向量召回。
CREATE TABLE knowledge_image_signature (
    document_id uuid PRIMARY KEY REFERENCES knowledge_document ON DELETE CASCADE,
    file_version int NOT NULL,
    lease_id uuid,
    retry_at timestamptz NOT NULL,
    reason text
);
DO $migration$
DECLARE
    ns text;
BEGIN
    SELECT n.nspname INTO STRICT ns FROM pg_extension e JOIN pg_namespace n ON n.oid=e.extnamespace
        WHERE e.extname='vector';
    EXECUTE format('ALTER TABLE knowledge_image_signature ADD COLUMN appearance %I.vector(384)',ns);
END $migration$;
CREATE INDEX knowledge_picture_queue ON knowledge_document(knowledge_base_id,indexed_at,id)
    WHERE format IN ('JPEG','PNG') AND indexed_at IS NOT NULL;
