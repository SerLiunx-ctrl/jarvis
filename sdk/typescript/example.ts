import { Jarvis } from './jarvis.ts'

const client = Jarvis.fromEnv()
const [library] = (await client.listKnowledgeBases()).records
if (library) {
  const hits = await client.search({ knowledgeBaseIds: [library.id], question: '如何配置通知？', topK: 3 })
  for (const hit of hits.records) console.log(hit.fileName, hit.content)
  const [first] = hits.records
  if (first) console.log((await client.getChunkContext(library.id, first.documentId, first.chunkId)).chunks)
} else {
  console.log('尚无可用的已授权知识库。')
}
