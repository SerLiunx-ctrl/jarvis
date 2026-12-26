CREATE TABLE account (
                         id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
                         username TEXT NOT NULL UNIQUE,
                         password_hash TEXT NOT NULL,
                         created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE knowledge_base (
                                id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
                                owner_account_id UUID NOT NULL,
                                name TEXT NOT NULL,
                                created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                CONSTRAINT fk_knowledge_base_owner_account
                                    FOREIGN KEY (owner_account_id)
                                        REFERENCES account (id)
                                        ON DELETE RESTRICT
);

CREATE INDEX idx_knowledge_base_owner_account_id
    ON knowledge_base (owner_account_id);