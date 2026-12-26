\set ON_ERROR_STOP on
-- 从应用数据表所在 schema 运行。用 -v dims=1024 指定已生效模型的维度。
-- 仅部署人员在独立连接中手动执行，CREATE INDEX CONCURRENTLY 不能放入事务。
SELECT (:'dims'::integer BETWEEN 1 AND 2000) AS valid_dim \gset
\if :valid_dim
SELECT format(
    'CREATE INDEX CONCURRENTLY IF NOT EXISTS %I ON %s USING hnsw ((embedding::%I.vector(%s)) %I.vector_cosine_ops) WITH (m=16,ef_construction=64) WHERE %I.vector_dims(embedding)=%s',
    'knowledge_chunk_hnsw_'||:'dims'::integer,
    'knowledge_document_chunk'::regclass,
    n.nspname, :'dims'::integer, n.nspname, n.nspname, :'dims'::integer
) FROM pg_extension e JOIN pg_namespace n ON n.oid=e.extnamespace WHERE e.extname='vector'
\gexec
ANALYZE knowledge_document_chunk;
SELECT s.indexrelname AS index_name,i.indisvalid AS available,pg_size_pretty(pg_relation_size(i.indexrelid)) AS size,
       s.idx_scan AS scans,s.idx_tup_read AS tuples_read
FROM pg_stat_user_indexes s JOIN pg_index i ON s.indexrelid=i.indexrelid
WHERE s.relid='knowledge_document_chunk'::regclass AND s.indexrelname='knowledge_chunk_hnsw_'||:'dims'::integer;
\else
\echo '需要指定 1 到 2000 之间的向量维度。'
\quit
\endif
