ALTER TABLE knowledge_base
    ADD COLUMN search_revision UUID NOT NULL DEFAULT gen_random_uuid();

ALTER TABLE knowledge_document
    ADD COLUMN search_revision UUID NOT NULL DEFAULT gen_random_uuid();
