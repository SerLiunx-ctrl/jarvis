import assert from 'node:assert/strict'
import { Jarvis } from '../typescript/jarvis.ts'

const client = Jarvis.fromEnv()
const library = process.env.JARVIS_TEST_LIBRARY!
const document = process.env.JARVIS_TEST_TABLE!
assert.ok((await client.listKnowledgeBases()).records.length)
const hits = await client.search({
  knowledgeBaseIds: [library], question: '金额', strategy: { mode: 'KEYWORD' }, filters: { documentIds: [document] },
})
const [hit] = hits.records
assert.ok(hit)
assert.equal(hit.knowledgeBaseId, library)
assert.equal(hit.documentId, document)
const { chunks } = await client.getChunkContext(library, document, hit.chunkId, 0)
assert.equal(chunks.length, 1)
assert.equal(chunks[0].id, hit.chunkId)
const table = await client.queryTable({ knowledgeBaseId: library, documentId: document, aggregate: 'SUM', metric: '金额' })
assert.equal(Number(table.summary.total?.value), 37.5)
