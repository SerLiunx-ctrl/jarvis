CREATE TABLE knowledge_file (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    owner_account_id UUID NOT NULL REFERENCES account (id) ON DELETE RESTRICT,
    file_name TEXT NOT NULL,
    format TEXT NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
    storage_bucket TEXT,
    legacy_knowledge_base_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_knowledge_file_owner_created
    ON knowledge_file (owner_account_id, created_at DESC, id DESC);

-- 历史文件以原文档标识入库，保留原存储位置及时间。
INSERT INTO knowledge_file (
    id, owner_account_id, file_name, format, size_bytes, storage_bucket, legacy_knowledge_base_id, created_at, updated_at
)
SELECT document.id, knowledge_base.owner_account_id, document.file_name, document.format,
       document.size_bytes, document.storage_bucket, document.knowledge_base_id, document.created_at, document.created_at
FROM knowledge_document document
JOIN knowledge_base ON knowledge_base.id = document.knowledge_base_id;

ALTER TABLE knowledge_document ADD COLUMN file_id UUID;
UPDATE knowledge_document SET file_id = id;

ALTER TABLE knowledge_document
    ALTER COLUMN file_id SET NOT NULL,
    ADD CONSTRAINT fk_knowledge_document_file FOREIGN KEY (file_id) REFERENCES knowledge_file (id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_knowledge_document_knowledge_base_file UNIQUE (knowledge_base_id, file_id);

CREATE INDEX idx_knowledge_document_file_id ON knowledge_document (file_id);
