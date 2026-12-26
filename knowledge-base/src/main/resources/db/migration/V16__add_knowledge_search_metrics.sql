CREATE TABLE knowledge_search_metric (
    owner_account_id UUID NOT NULL,
    bucket_start TIMESTAMPTZ NOT NULL,
    scope_id TEXT NOT NULL,
    channel TEXT NOT NULL CHECK (channel IN ('PLATFORM', 'OPEN_API')),
    cache_use TEXT NOT NULL CHECK (cache_use IN ('HIT', 'MISS', 'SKIPPED', 'ERROR')),
    succeeded BOOLEAN NOT NULL,
    matched BOOLEAN NOT NULL,
    recalled BOOLEAN NOT NULL,
    latency_ceiling_ms BIGINT NOT NULL CHECK (latency_ceiling_ms >= 0),
    request_count BIGINT NOT NULL CHECK (request_count > 0),
    PRIMARY KEY (owner_account_id, bucket_start, scope_id, channel, cache_use, succeeded, matched, recalled,
                 latency_ceiling_ms),
    CHECK (NOT matched OR succeeded)
);

CREATE INDEX idx_knowledge_search_metric_retention ON knowledge_search_metric (bucket_start);

CREATE TABLE knowledge_search_metric_batch (
    id UUID PRIMARY KEY,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_knowledge_search_metric_batch_retention ON knowledge_search_metric_batch (received_at);
