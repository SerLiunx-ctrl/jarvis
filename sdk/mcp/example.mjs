import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js'

const { JARVIS_BASE_URL, JARVIS_APP_ID, JARVIS_APP_KEY } = process.env
if (!JARVIS_BASE_URL || !JARVIS_APP_ID || !JARVIS_APP_KEY) throw new Error('请设置 Jarvis 服务地址及应用凭据')
const url = new URL(JARVIS_BASE_URL.replace(/\/+$/, '') + '/api/open/v1/mcp')
const local = url.protocol === 'http:' && ['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname)
if (url.username || url.password || url.search || url.hash || (!local && url.protocol !== 'https:')) {
  throw new Error('远程地址必须使用 HTTPS 且不含凭据、查询或片段')
}
const transport = new StreamableHTTPClientTransport(url, {
  requestInit: {
    headers: { 'X-App-Id': JARVIS_APP_ID, 'X-App-Key': JARVIS_APP_KEY },
    redirect: 'error',
  },
})
const client = new Client({ name: 'jarvis-mcp-example', version: '1.0.0' })

async function run(name, args) {
  const result = await client.callTool({ name, arguments: args })
  if (result.isError) throw new Error(result.content[0]?.text || '工具执行失败')
  return result.structuredContent
}

try {
  await client.connect(transport)
  const { tools } = await client.listTools()
  console.log('协议版本', transport.protocolVersion, '可用工具', tools.map(tool => tool.name))
  const libraries = await run('list_knowledge_bases', { page: 1, size: 20 })
  if (libraries.records.length) {
    const knowledgeBaseId = process.env.JARVIS_KNOWLEDGE_BASE_ID || libraries.records[0].id
    const documents = await run('list_documents', { knowledgeBaseId })
    console.log('文档数量', documents.total)
    if (documents.records.length) {
      const document = await run('get_document', { knowledgeBaseId, documentId: documents.records[0].id })
      console.log('文档状态', document.status)
    }
    const results = await run('search_knowledge', {
      knowledgeBaseIds: [knowledgeBaseId], question: process.argv[2] || '如何配置通知？', topK: 3,
    })
    console.log('命中数量', results.records.length)
    const [hit] = results.records
    if (hit) {
      const context = await run('get_chunk_context', { knowledgeBaseId, documentId: hit.documentId, chunkId: hit.chunkId })
      console.log('上下文切片数', context.chunks.length)
    }
  }
} finally {
  await client.close()
}
