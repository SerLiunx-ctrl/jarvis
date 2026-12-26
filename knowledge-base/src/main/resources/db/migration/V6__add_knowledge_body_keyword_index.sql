-- 中文连续文本按相邻双字建索引。技术词保留连接符，正文额外收录复合词的各部分。
CREATE FUNCTION knowledge_body_search_terms(source TEXT, include_compound_parts BOOLEAN)
RETURNS TEXT[]
LANGUAGE SQL
IMMUTABLE STRICT PARALLEL SAFE
SET search_path = pg_catalog
AS $function$
    WITH tokens AS (
        SELECT token[1] AS han, token[2] AS word
        FROM regexp_matches(
            lower(normalize(source, NFKC) COLLATE "C"),
            U&'([\3400-\4DBF\4E00-\9FFF\F900-\FAFF\+020000-\+0323AF]+)|([a-z0-9]+(?:[._-][a-z0-9]+)*)',
            'g'
        ) AS matches(token)
    ), terms AS (
        SELECT substr(han, start_at, 2) AS term
        FROM tokens
        CROSS JOIN LATERAL generate_series(1, greatest(1, char_length(han) - 1)) AS positions(start_at)
        WHERE han IS NOT NULL
        UNION
        SELECT word FROM tokens WHERE word IS NOT NULL
        UNION
        SELECT part
        FROM tokens
        CROSS JOIN LATERAL regexp_split_to_table(word, '[._-]') AS parts(part)
        WHERE include_compound_parts AND word ~ '[._-]'
    )
    -- 跳过长编码串，避免超出 GIN 单个索引项的大小限制。
    SELECT ARRAY(SELECT term FROM terms WHERE char_length(term) <= 512)
$function$;

ALTER TABLE knowledge_document_chunk
    ADD COLUMN body_search_terms TEXT[]
        GENERATED ALWAYS AS (knowledge_body_search_terms(content, true)) STORED;

CREATE INDEX idx_knowledge_document_chunk_body_search_terms
    ON knowledge_document_chunk USING GIN (body_search_terms);
