-- 模型密钥仅以加密信封保存，普通账号仅能看到启用的模型标识与参数。
CREATE TABLE knowledge_model (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    kind text NOT NULL CHECK(kind IN ('CHAT','EMBEDDING','RERANK','VISION','OCR')),
    provider text NOT NULL CHECK(provider IN ('ollama','openai-compatible')),
    name varchar(180) NOT NULL,
    endpoint text NOT NULL,
    secret text,
    dimensions integer CHECK(dimensions BETWEEN 1 AND 16000),
    timeout_seconds integer NOT NULL CHECK(timeout_seconds BETWEEN 1 AND 180),
    concurrency integer NOT NULL CHECK(concurrency BETWEEN 1 AND 256),
    unit_price numeric(15,6) NOT NULL DEFAULT 0 CHECK(unit_price>=0),
    enabled boolean NOT NULL DEFAULT TRUE,
    last_check timestamptz,
    healthy boolean,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(kind,provider,name)
);
CREATE TABLE knowledge_model_call (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_id uuid,
    kind text NOT NULL,
    provider text NOT NULL,
    name text NOT NULL,
    operation text NOT NULL,
    elapsed_ms bigint NOT NULL,
    units bigint NOT NULL,
    amount numeric(22,9) NOT NULL,
    success boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX knowledge_model_call_time ON knowledge_model_call(created_at DESC,id);
CREATE INDEX knowledge_model_call_model ON knowledge_model_call(model_id,created_at DESC);
CREATE TABLE knowledge_intelligence (
    knowledge_base_id uuid PRIMARY KEY REFERENCES knowledge_base ON DELETE CASCADE,
    chat_model_id uuid REFERENCES knowledge_model,
    rerank_model_id uuid REFERENCES knowledge_model,
    vision_model_id uuid REFERENCES knowledge_model,
    ocr_model_id uuid REFERENCES knowledge_model,
    rewrite boolean NOT NULL DEFAULT false,
    semantic boolean NOT NULL DEFAULT false,
    semantic_threshold double precision NOT NULL DEFAULT 0.55 CHECK(semantic_threshold BETWEEN 0 AND 1),
    parent_children integer NOT NULL DEFAULT 0 CHECK(parent_children=0 OR parent_children BETWEEN 2 AND 12),
    incremental boolean NOT NULL DEFAULT true
);
