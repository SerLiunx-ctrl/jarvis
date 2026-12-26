/** 适用于 Node.js 22+ 的服务端客户端。请勿在浏览器中暴露应用密钥。 */
import { openAsBlob } from 'node:fs'
import { basename } from 'node:path'

type Page<T> = { records: T[]; page: number; size: number; total: number }
type Library = { id: string; name: string }
type IndexSettings = {
  embeddingProvider: string; embeddingModel: string; embeddingDimensions: number
  chunkSizeCharacters: number; chunkOverlapCharacters: number
}
type LibraryDetail = Library & IndexSettings & { createdAt: string; updatedAt: string; enabled: boolean }
type Publication = { indexedVersion: number | null; latestVersion: number; outdated: boolean }
type DocumentInfo = Publication & {
  reviewState: 'DRAFT' | 'PENDING' | 'REJECTED' | 'APPROVED' | 'PUBLISHED' | 'ARCHIVED'
  priority: number
  id: string; knowledgeBaseId: string; fileId: string; fileName: string; format: string
  status: 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED'
  indexProgress: { stage: string; processedChunks: number; totalChunks: number | null; updatedAt: string | null }
  chunkCount: number | null; indexedAt: string | null; indexError: string | null
}
type Chunk = {
  id: string; documentId: string; content: string; chunkIndex: number; headingPath: string | null
  pageNumber?: number; sheetName?: string; cellRange?: string
}
type Hit = Omit<Chunk, 'id'> & Publication & {
  scoreDetails?: {
    vector: number; keyword: number; title: number; rankFusion: number; titleBonus: number
    model: number; manual: number; action: 'PIN' | 'DEMOTE' | null
  } | null
  chunkId: string; fileName: string; knowledgeBaseId: string; knowledgeBaseName: string
  score: number; similarity: number; ranks: Record<string, number>
  context: { chunkId: string; chunkIndex: number; content: string; headingPath: string | null }[]
}
export interface Query {
  knowledgeBaseIds: string[]
  question: string
  topK?: number
  strategy?: {
    mode?: 'HYBRID' | 'KEYWORD' | 'VECTOR'; topK?: number; minScore?: number
    vectorWeight?: number; keywordWeight?: number; titleWeight?: number
    contextWindow?: number; rerankModel?: 'LOCAL' | 'RRF'; deduplicate?: boolean
  }
  filters?: { documentIds?: string[]; tags?: string[]; formats?: string[]; from?: string; to?: string; metadata?: Record<string,string> }
}

export interface TableQuery {
  knowledgeBaseId: string; documentId: string; sheetName?: string; headerRow?: number; question?: string
  columns?: string[]; page?: number; size?: number; groupBy?: string; metric?: string; rateValue?: string
  aggregate?: 'COUNT'|'DISTINCT'|'SUM'|'AVG'|'MIN'|'MAX'|'RATE'
  filters?: { column: string; operator: 'EQ'|'NE'|'CONTAINS'|'GT'|'GTE'|'LT'|'LTE'|'MONTH'|'EMPTY'|'NOT_EMPTY'; value?: string }[]
  sortBy?: string; descending?: boolean; key?: string; differencesOnly?: boolean
  compare?: { documentId: string; sheetName?: string; headerRow?: number; key?: string }
}
type Total = { group: string; value: string | null; count: number; included: number; cellRange: string | null }
export interface TableResult {
  sheets: string[]; sheetName: string; comparisonSheets: string[]; headerRow: number; warnings: string[]
  columns: { key: string; label: string; type: string }[]; matchedRows: number
  plan: Pick<TableQuery,'filters'|'groupBy'|'aggregate'|'metric'|'rateValue'|'sortBy'|'descending'>
  rows: Page<{ documentId: string; sheetName: string; cellRange: string; rowNumber: number; cells: Record<string,string>
    comparison: { status: string; sheetName: string; cellRange: string | null; previous: Record<string,string> } | null }>
  groups: Page<Total>
  summary: { total: Total | null; added: number; changed: number; removed: number; unchanged: number }
}
export interface SearchResult {
  records: Hit[]
  requestId: string
  elapsedMs: number
  cache: string
  libraries: { knowledgeBaseId: string; name: string; matches: number; status: string }[]
  diagnostics: { channel: string; count: number; elapsedMs: number }[]
  trace: { knowledgeBaseIds: string[]; channel: string; model: string; count: number; elapsedMs: number; queries: string[] }[]
}

export class JarvisError extends Error {
  readonly status: number
  readonly code?: number

  constructor(message: string, status: number, code?: number) {
    super(message)
    this.status = status
    this.code = code
  }
}

export class Jarvis {
  readonly #url: string
  readonly #headers: Record<string, string>
  readonly #timeoutMs: number

  constructor(base: string, appId: string, appKey: string, timeoutMs = 60_000) {
    const url = new URL(base)
    const local = url.protocol === 'http:' && ['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname)
    if (url.username || url.password || url.hash || url.search || (!local && url.protocol !== 'https:')) {
      throw new Error('请提供 HTTPS 服务地址，本机调试可用 HTTP')
    }
    if (!appId || !appKey) throw new Error('缺少应用凭据')
    this.#url = url.href.replace(/\/+$/, '') + '/api/open/v1/knowledge-bases'
    this.#headers = { 'X-App-Id': appId, 'X-App-Key': appKey, Accept: 'application/json' }
    this.#timeoutMs = timeoutMs
  }

  static fromEnv() {
    const { JARVIS_BASE_URL, JARVIS_APP_ID, JARVIS_APP_KEY } = process.env
    if (!JARVIS_BASE_URL || !JARVIS_APP_ID || !JARVIS_APP_KEY) throw new Error('缺少 Jarvis 环境变量')
    return new Jarvis(JARVIS_BASE_URL, JARVIS_APP_ID, JARVIS_APP_KEY)
  }

  async #request<T>(method: string, suffix = '', params: Record<string, string | number> = {}, body?: object, key?: string): Promise<T> {
    const url = new URL(this.#url + suffix)
    for (const [name, value] of Object.entries(params)) url.searchParams.set(name, String(value))
    const headers = new Headers(this.#headers)
    if (key !== undefined) headers.set('Idempotency-Key', key)
    if (body && !(body instanceof FormData)) headers.set('Content-Type', 'application/json')
    const response = await fetch(url, {
      headers, method, body: body instanceof FormData ? body : JSON.stringify(body),
      signal: AbortSignal.timeout(this.#timeoutMs), redirect: 'manual',
    })
    const result = await response.json().catch(() => null) as { code: number; message: string; data: T } | null
    if (!response.ok || result?.code !== 200) {
      throw new JarvisError(result?.message || '请求失败', response.status, result?.code)
    }
    return result.data
  }

  listKnowledgeBases(page = 1, size = 20) {
    return this.#request<Page<Library>>('GET', '', { page, size })
  }

  getKnowledgeBase(knowledgeBaseId: string) {
    return this.#request<LibraryDetail>('GET', '/detail', { knowledgeBaseId })
  }

  createKnowledgeBase(name: string, settings: Partial<IndexSettings> = {}) {
    return this.#request<LibraryDetail>('POST', '', {}, { ...settings, name })
  }

  updateKnowledgeBase(knowledgeBaseId: string, settings: Partial<IndexSettings & { name: string }>) {
    return this.#request<LibraryDetail>('PUT', '', {}, { ...settings, knowledgeBaseId })
  }

  deleteKnowledgeBase(knowledgeBaseId: string) {
    return this.#request<null>('DELETE', '', { knowledgeBaseId })
  }

  listDocuments(knowledgeBaseId: string, page = 1, size = 20) {
    return this.#request<Page<DocumentInfo>>('GET', '/documents', { knowledgeBaseId, page, size })
  }

  getDocument(knowledgeBaseId: string, documentId: string) {
    return this.#request<DocumentInfo>('GET', '/documents/detail', { knowledgeBaseId, documentId })
  }

  reindex(knowledgeBaseId: string, documentId: string) {
    return this.#request<DocumentInfo>('POST', '/documents/reindex', {}, { knowledgeBaseId, documentId })
  }

  deleteDocument(knowledgeBaseId: string, documentId: string) {
    return this.#request<null>('DELETE', '/documents', { knowledgeBaseId, documentId })
  }

  listChunks(knowledgeBaseId: string, documentId: string, page = 1, size = 20) {
    return this.#request<Page<Chunk>>('GET', '/documents/chunks', { knowledgeBaseId, documentId, page, size })
  }

  getChunkContext(knowledgeBaseId: string, documentId: string, chunkId: string, window = 2) {
    return this.#request<{ knowledgeBaseId: string; documentId: string; chunkId: string; chunks: Chunk[] }>(
      'GET', '/documents/chunks/context', { knowledgeBaseId, documentId, chunkId, window })
  }

  search(query: Query) {
    return this.#request<SearchResult>('POST', '/search', {}, query)
  }

  batch(queries: Query[]) {
    return this.#request<SearchResult[]>('POST', '/search/batch', {}, { queries })
  }

  queryTable(input: TableQuery) {
    return this.#request<TableResult>('POST', '/tables/query', {}, input)
  }

  async importDocuments(knowledgeBaseId: string, paths: string[], chunkSize?: number, overlap?: number) {
    if (!paths.length || paths.length > 20) throw new Error('请提供 1 至 20 个文件')
    const form = new FormData()
    form.set('knowledgeBaseId', knowledgeBaseId)
    for (const path of paths) form.append('files', await openAsBlob(path), basename(path))
    if (chunkSize !== undefined) form.set('chunkSizeCharacters', String(chunkSize))
    if (overlap !== undefined) form.set('chunkOverlapCharacters', String(overlap))
    return this.#request<{importId: string; knowledgeBaseId: string; documents: DocumentInfo[]}>('POST', '/documents/imports', {}, form)
  }

  importProgress(knowledgeBaseId: string, importId: string) {
    return this.#request<{importId: string; knowledgeBaseId: string; documents: DocumentInfo[]}>('GET', '/documents/imports', {knowledgeBaseId,importId})
  }

  changes(knowledgeBaseId: string, cursor?: number, size = 20) {
    return this.#request<{records: {cursor:number;documentId:string;kind:'INSERT'|'UPDATE'|'DELETE';changedAt:string}[];nextCursor:number;hasMore:boolean}>(
      'GET', '/changes', {knowledgeBaseId, size, ...(cursor === undefined ? {} : {cursor})})
  }

  health(knowledgeBaseId: string, probe = false) {
    return this.#request<{version:string;vectorStore:boolean;embedding:boolean|null;indexed:number;pending:number;failed:number}>(
      'GET', '/health', {knowledgeBaseId, probe: String(probe)})
  }

  async upload(knowledgeBaseId: string, path: string, idempotencyKey?: string, chunkSize?: number, overlap?: number) {
    const form = new FormData()
    form.set('knowledgeBaseId', knowledgeBaseId)
    form.set('file', await openAsBlob(path), basename(path))
    if (chunkSize !== undefined) form.set('chunkSizeCharacters', String(chunkSize))
    if (overlap !== undefined) form.set('chunkOverlapCharacters', String(overlap))
    return this.#request<DocumentInfo>('POST', '/documents', {}, form, idempotencyKey)
  }
}
