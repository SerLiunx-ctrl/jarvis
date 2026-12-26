ALTER TABLE knowledge_document_chunk
    ADD COLUMN page_number INTEGER CHECK (page_number > 0),
    ADD COLUMN sheet_name TEXT,
    ADD COLUMN cell_range TEXT,
    ADD CONSTRAINT chk_knowledge_chunk_source_location CHECK (
        (sheet_name IS NULL AND cell_range IS NULL)
        OR (sheet_name IS NOT NULL AND cell_range IS NOT NULL AND page_number IS NULL)
    );
