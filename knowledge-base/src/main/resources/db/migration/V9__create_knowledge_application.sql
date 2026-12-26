CREATE TABLE knowledge_application (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    owner_account_id UUID NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    name TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 100),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    app_key_digest BYTEA NOT NULL CHECK (octet_length(app_key_digest) = 32),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_knowledge_application_owner
    ON knowledge_application (owner_account_id, created_at DESC, id DESC);

CREATE TABLE knowledge_application_grant (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES knowledge_application (id) ON DELETE CASCADE,
    knowledge_base_id UUID NOT NULL REFERENCES knowledge_base (id) ON DELETE CASCADE,
    CONSTRAINT uq_knowledge_application_grant UNIQUE (application_id, knowledge_base_id)
);

CREATE INDEX idx_knowledge_application_grant_knowledge_base
    ON knowledge_application_grant (knowledge_base_id);
