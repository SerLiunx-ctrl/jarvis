ALTER TABLE knowledge_base ADD COLUMN search_settings JSONB NOT NULL DEFAULT '{}';

CREATE TABLE knowledge_search_activity (
    account_id UUID NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    knowledge_base_id UUID NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    bucket_date DATE NOT NULL DEFAULT CURRENT_DATE,
    question TEXT NOT NULL,
    question_digest BYTEA NOT NULL,
    searches BIGINT NOT NULL DEFAULT 1,
    misses BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, bucket_date, knowledge_base_id, question_digest)
);
CREATE INDEX idx_knowledge_search_activity_date ON knowledge_search_activity(bucket_date);

CREATE TABLE knowledge_search_evaluation (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id UUID NOT NULL REFERENCES account(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    samples JSONB NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_search_evaluation_account ON knowledge_search_evaluation(account_id, updated_at DESC, id);

CREATE TABLE knowledge_search_run (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    evaluation_id UUID NOT NULL REFERENCES knowledge_search_evaluation(id) ON DELETE CASCADE,
    report JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_search_run_evaluation ON knowledge_search_run(evaluation_id, created_at DESC, id);
