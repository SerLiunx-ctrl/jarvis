import type { AppearanceSettings } from './components/Appearance'

export interface ApiResult<T> {
  data: T | null
  code: number
  message: string
}

export interface PageQuery {
  page?: number
  size?: number
}

export interface PageResult<T> {
  records: T[]
  page: number
  size: number
  total: number
}

export interface Credentials {
  username: string
  password: string
}

export interface AccountResponse {
  id: string
  username: string
  createdAt: string
}

export type AccountAppearanceInput = Omit<AppearanceSettings, 'theme'> & { themeMode: AppearanceSettings['theme'] }
export type AccountAppearanceResponse = { [Field in keyof AccountAppearanceInput]: AccountAppearanceInput[Field] | null }

export interface TokenResponse {
  accessToken: string
  tokenType: string
  expiresIn: number
}

export type EmbeddingProvider = 'ollama' | 'openai-compatible'
export type DocumentFormat = 'TXT' | 'MARKDOWN' | 'DOC' | 'DOCX' | 'XLS' | 'XLSX' | 'PDF' | 'PNG' | 'JPEG' | 'PPT' | 'PPTX' | 'CSV' | 'JSON' | 'XML' | 'HTML'
const DOCUMENT_EXTENSIONS = ['.txt', '.md', '.markdown', '.doc', '.docx', '.xls', '.xlsx', '.pdf', '.png', '.jpg', '.jpeg', '.ppt', '.pptx', '.csv', '.json', '.xml', '.htm', '.html']
export const DOCUMENT_FILE_ACCEPT = DOCUMENT_EXTENSIONS.join(',')
export const DOCUMENT_FORMAT_LABELS: Record<DocumentFormat, string> = {
  TXT: 'TXT', MARKDOWN: 'Markdown', DOC: 'DOC', DOCX: 'DOCX', XLS: 'XLS', XLSX: 'XLSX', PDF: 'PDF', PNG: 'PNG', JPEG: 'JPEG',
  PPT: 'PPT', PPTX: 'PPTX', CSV: 'CSV', JSON: 'JSON', XML: 'XML', HTML: 'HTML',
}

export function isSupportedDocumentFile(name: string) {
  const lowerName = name.toLowerCase()
  return DOCUMENT_EXTENSIONS.some(extension => lowerName.endsWith(extension))
}
export type DocumentStatus = 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED'

export interface KnowledgeDocumentIndexProgress {
  stage: 'QUEUED' | 'PAUSED' | 'CANCELLED' | 'PARSING' | 'CHUNKING' | 'EMBEDDING' | 'PUBLISHING' | 'COMPLETED' | 'FAILED'
  processedChunks: number
  totalChunks: number | null
  updatedAt: string | null
}

export interface KnowledgeIndexSettings {
  embeddingProvider: EmbeddingProvider
  embeddingModel: string
  embeddingDimensions: number
  chunkSizeCharacters: number
  chunkOverlapCharacters: number
}

export interface KnowledgeBaseRequest extends Partial<KnowledgeIndexSettings> {
  name: string
  fileIds?: string[]
  processing?: import('./components/ProcessingTemplates').ProcessingRules
}

export interface KnowledgeBaseUpdateRequest extends Partial<KnowledgeBaseRequest> {
  knowledgeBaseId: string
  enabled?: boolean
}

export interface KnowledgeBaseResponse extends KnowledgeIndexSettings {
  id: string
  name: string
  enabled: boolean
  createdAt: string
  updatedAt: string
}

export interface KnowledgeBaseSummary extends KnowledgeBaseResponse {
  documentCount: number
  applications: Pick<ApplicationResponse, 'appId' | 'name' | 'enabled'>[]
}

export interface KnowledgeBaseFilterOptions {
  embeddingModels: string[]
  applications: KnowledgeBaseSummary['applications']
}

export interface ApplicationResponse {
  appId: string
  name: string
  enabled: boolean
  createdAt: string
  knowledgeBaseIds: string[]
}

export interface ApplicationCreateRequest {
  name: string
  knowledgeBaseIds?: string[]
}

export interface ApplicationUpdateRequest extends Partial<ApplicationCreateRequest> {
  appId: string
  enabled?: boolean
}

export interface ApplicationCredentialResponse {
  application: ApplicationResponse
  appKey: string
}

export interface DocumentUploadOptions {
  chunkSizeCharacters?: number
  chunkOverlapCharacters?: number
}

export interface KnowledgeFileReference {
  knowledgeBaseId: string
  name: string
  documentId: string
  status: DocumentStatus
}

export interface AccountFileResponse {
  id: string
  fileName: string
  format: DocumentFormat
  sizeBytes: number
  createdAt: string
  updatedAt: string
  referenceCount: number
  references: KnowledgeFileReference[]
  folder: string
  tags: string[]
  currentVersion: number
  sha256: string | null
}

export interface KnowledgeDocumentResponse {
  reviewState?: string
  priority?: number
  indexedVersion?: number
  latestVersion?: number
  outdated?: boolean
  id: string
  knowledgeBaseId: string
  fileId: string
  fileName: string
  format: DocumentFormat
  sizeBytes: number
  status: DocumentStatus
  createdAt: string
  indexAttempts: number
  chunkCount: number | null
  indexedAt: string | null
  indexError: string | null
  indexProgress: KnowledgeDocumentIndexProgress
  embeddingProvider: EmbeddingProvider | null
  embeddingModel: string | null
  embeddingDimensions: number | null
  chunkSizeCharacters: number | null
  chunkOverlapCharacters: number | null
}

export interface DocumentChunkSource {
  headingPath: string | null
  pageNumber?: number
  sheetName?: string
  cellRange?: string
}

export interface KnowledgeDocumentChunkResponse extends DocumentChunkSource {
  id: string
  documentId: string
  chunkIndex: number
  content: string
  createdAt: string
}

export interface KnowledgeSearchRequest {
  knowledgeBaseIds: string[]
  question: string
  topK?: number
}

export interface KnowledgeSearchMatch extends DocumentChunkSource {
  indexedVersion?: number
  latestVersion?: number
  outdated?: boolean
  chunkId: string
  content: string
  similarity: number
  chunkIndex: number
  documentId: string
  fileName: string
  knowledgeBaseId: string
  knowledgeBaseName: string
}

export interface KnowledgeSearchResponse {
  records: KnowledgeSearchMatch[]
}

export type SearchMetricRange = '24h' | '7d' | '30d'
export type SearchMetricSource = 'PLATFORM' | 'OPEN_API'

export interface SearchMetricSummary {
  requests: number
  succeeded: number
  matched: number
  matchRate: number | null
  cacheHits: number
  cacheLookups: number
  cacheErrors: number
  cacheUseRate: number | null
  recallRequests: number
  successfulRecalls: number
  recallSuccessRate: number | null
  latencyP50Ms: number | null
  latencyP95Ms: number | null
  cacheLatencyP95Ms: number | null
  recallLatencyP95Ms: number | null
}

export interface SearchMetricsResponse {
  from: string
  to: string
  interval: 'hour' | 'day'
  summary: SearchMetricSummary
  trend: { start: string; metrics: SearchMetricSummary }[]
}

/**
 * 保存后端返回的业务错误码和 HTTP 状态，供页面区分登录失效及其他失败情形。
 */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: number | null = null,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

const BASE_URL = (import.meta.env.VITE_API_BASE_URL?.trim() || '/api').replace(/\/+$/, '')
const ACCOUNT_APPEARANCE = '/account/settings/appearance'
const KNOWLEDGE_BASES = '/knowledge-bases'
const DOCUMENTS = `${KNOWLEDGE_BASES}/documents`
const FILES = '/files'
const SUCCESS_CODE = 200

type QueryParameters = Record<string, string | number | boolean | undefined>

interface RequestOptions {
  token?: string
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  query?: QueryParameters
  json?: unknown
  form?: FormData
  binary?: boolean
}

function buildUrl(path: string, query?: QueryParameters): string {
  const parameters = new URLSearchParams()
  for (const [name, value] of Object.entries(query ?? {})) {
    if (value !== undefined) {
      parameters.set(name, String(value))
    }
  }
  const suffix = parameters.toString()
  return `${BASE_URL}${path}${suffix ? `?${suffix}` : ''}`
}

function fallbackMessage(status: number): string {
  switch (status) {
    case 400:
      return '请求参数无效'
    case 401:
      return '身份验证失败，请重新登录'
    case 403:
      return '没有权限执行此操作'
    case 404:
      return '请求的资源不存在'
    case 409:
      return '请求与当前资源状态冲突'
    case 413:
      return '上传文件大小超过限制'
    case 415:
      return '请求格式不受支持'
    case 429:
      return '请求过于频繁，请稍后重试'
    default:
      return status >= 500 ? '服务暂不可用，请稍后重试' : '请求失败，请稍后重试'
  }
}

function isApiResult(value: unknown): value is ApiResult<unknown> {
  return (
    typeof value === 'object' &&
    value !== null &&
    'data' in value &&
    'code' in value &&
    typeof value.code === 'number' &&
    Number.isInteger(value.code) &&
    'message' in value &&
    typeof value.message === 'string'
  )
}

export async function request<T>(
  path: string,
  { token, method = 'GET', query, json, form, binary }: RequestOptions = {},
): Promise<T> {
  const headers = new Headers({ Accept: binary ? 'application/octet-stream, application/zip, application/json' : 'application/json' })
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }

  const init: RequestInit = { method, headers }
  if (form) {
    init.body = form
  } else if (json !== undefined) {
    headers.set('Content-Type', 'application/json')
    init.body = JSON.stringify(json)
  }

  let response: Response
  try {
    response = await fetch(buildUrl(path, query), init)
  } catch {
    throw new ApiError('无法连接知识库服务，请检查网络后重试', 0)
  }

  if (token && response.status === 401 && typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent('jarvis:session-expired', { detail: token }))
  }

  if (binary && response.ok) return await response.blob() as T

  const result: unknown = await response.json().catch(() => null)
  if (token && response.status === 403 && typeof window !== 'undefined') {
    if (isApiResult(result) && result.code === 2006) {
      window.dispatchEvent(new CustomEvent('jarvis:account-disabled', { detail: token }))
    } else if (path !== '/account/access') {
      window.dispatchEvent(new CustomEvent('jarvis:access-changed', { detail: token }))
    }
  }
  if (!isApiResult(result)) {
    throw new ApiError(
      response.ok ? '知识库服务返回了无法识别的响应' : fallbackMessage(response.status),
      response.status,
    )
  }
  if (!response.ok || result.code !== SUCCESS_CODE) {
    throw new ApiError(result.message.trim() || fallbackMessage(response.status), response.status, result.code)
  }
  return result.data as T
}

export const api = {
  login(credentials: Credentials) {
    return request<TokenResponse>('/auth/login', { method: 'POST', json: credentials })
  },

  register(credentials: Credentials) {
    return request<AccountResponse>('/auth/register', { method: 'POST', json: credentials })
  },

  me(token: string) {
    return request<AccountResponse>('/auth/me', { token })
  },

  getAccountAppearance(token: string) {
    return request<AccountAppearanceResponse>(ACCOUNT_APPEARANCE, { token })
  },

  updateAccountAppearance(token: string, input: AccountAppearanceInput) {
    return request<AccountAppearanceInput>(ACCOUNT_APPEARANCE, { token, method: 'PUT', json: input })
  },

  logout(token: string) {
    return request<null>('/auth/logout', { token, method: 'POST' })
  },

  listKnowledgeBases(token: string, query?: PageQuery & { name?: string; embeddingModel?: string; appId?: string; bound?: boolean }) {
    return request<PageResult<KnowledgeBaseSummary>>(KNOWLEDGE_BASES, { token, query: { ...query } })
  },

  knowledgeBaseFilterOptions(token: string) {
    return request<KnowledgeBaseFilterOptions>(`${KNOWLEDGE_BASES}/filter-options`, { token })
  },

  getKnowledgeBase(token: string, knowledgeBaseId: string) {
    return request<KnowledgeBaseResponse>(`${KNOWLEDGE_BASES}/detail`, {
      token,
      query: { knowledgeBaseId },
    })
  },

  createKnowledgeBase(token: string, input: KnowledgeBaseRequest) {
    return request<KnowledgeBaseResponse>(KNOWLEDGE_BASES, { token, method: 'POST', json: input })
  },

  updateKnowledgeBase(token: string, input: KnowledgeBaseUpdateRequest) {
    return request<KnowledgeBaseResponse>(KNOWLEDGE_BASES, { token, method: 'PUT', json: input })
  },

  deleteKnowledgeBase(token: string, knowledgeBaseId: string) {
    return request<null>(KNOWLEDGE_BASES, { token, method: 'DELETE', query: { knowledgeBaseId } })
  },

  listApplications(token: string, pagination?: PageQuery) {
    return request<PageResult<ApplicationResponse>>('/applications', {
      token, query: { page: pagination?.page, size: pagination?.size },
    })
  },

  getApplication(token: string, appId: string) {
    return request<ApplicationResponse>('/applications/detail', { token, query: { appId } })
  },

  createApplication(token: string, input: ApplicationCreateRequest) {
    return request<ApplicationCredentialResponse>('/applications', { token, method: 'POST', json: input })
  },

  updateApplication(token: string, input: ApplicationUpdateRequest) {
    return request<ApplicationResponse>('/applications', { token, method: 'PUT', json: input })
  },

  rotateApplicationKey(token: string, appId: string) {
    return request<ApplicationCredentialResponse>('/applications/rotate-key', { token, method: 'POST', json: { appId } })
  },

  deleteApplication(token: string, appId: string) {
    return request<null>('/applications', { token, method: 'DELETE', query: { appId } })
  },

  listFiles(token: string, query?: PageQuery & { sortBy?: string; sortOrder?: string; name?: string; format?: DocumentFormat; referenced?: boolean; folder?: string; tag?: string; sha256?: string }) {
    return request<PageResult<AccountFileResponse>>(FILES, { token, query: { ...query } })
  },

  getFile(token: string, fileId: string) {
    return request<AccountFileResponse>(`${FILES}/detail`, { token, query: { fileId } })
  },

  uploadFile(token: string, file: File) {
    const form = new FormData()
    form.set('file', file)
    return request<AccountFileResponse>(FILES, { token, method: 'POST', form })
  },

  renameFile(token: string, input: { fileId: string; fileName: string }) {
    return request<AccountFileResponse>(FILES, { token, method: 'PUT', json: input })
  },

  deleteFile(token: string, fileId: string) {
    return request<null>(FILES, { token, method: 'DELETE', query: { fileId } })
  },

  downloadFile(token: string, fileId: string) {
    return request<Blob>(`${FILES}/download`, { token, query: { fileId }, binary: true })
  },

  linkDocument(token: string, knowledgeBaseId: string, fileId: string, options?: DocumentUploadOptions) {
    return request<KnowledgeDocumentResponse>(`${DOCUMENTS}/link`, {
      token, method: 'POST', json: { knowledgeBaseId, fileId, ...options },
    })
  },

  listDocuments(token: string, knowledgeBaseId: string, query?: PageQuery & { sortBy?: string; sortOrder?: string; name?: string; format?: DocumentFormat; status?: DocumentStatus }) {
    return request<PageResult<KnowledgeDocumentResponse>>(DOCUMENTS, {
      token,
      query: { ...query, knowledgeBaseId },
    })
  },

  getDocument(token: string, knowledgeBaseId: string, documentId: string) {
    return request<KnowledgeDocumentResponse>(`${DOCUMENTS}/detail`, {
      token,
      query: { knowledgeBaseId, documentId },
    })
  },

  reindexDocument(token: string, knowledgeBaseId: string, documentId: string) {
    return request<KnowledgeDocumentResponse>(`${DOCUMENTS}/reindex`, {
      token, method: 'POST', json: { knowledgeBaseId, documentId },
    })
  },

  uploadDocument(token: string, knowledgeBaseId: string, file: File, options?: DocumentUploadOptions) {
    const form = new FormData()
    form.set('knowledgeBaseId', knowledgeBaseId)
    form.set('file', file)
    if (options?.chunkSizeCharacters !== undefined) {
      form.set('chunkSizeCharacters', String(options.chunkSizeCharacters))
    }
    if (options?.chunkOverlapCharacters !== undefined) {
      form.set('chunkOverlapCharacters', String(options.chunkOverlapCharacters))
    }
    return request<KnowledgeDocumentResponse>(DOCUMENTS, { token, method: 'POST', form })
  },

  deleteDocument(token: string, knowledgeBaseId: string, documentId: string) {
    return request<null>(DOCUMENTS, { token, method: 'DELETE', query: { knowledgeBaseId, documentId } })
  },

  listChunks(token: string, knowledgeBaseId: string, documentId: string, pagination?: PageQuery) {
    return request<PageResult<KnowledgeDocumentChunkResponse>>(`${DOCUMENTS}/chunks`, {
      token,
      query: { knowledgeBaseId, documentId, page: pagination?.page, size: pagination?.size },
    })
  },

  search(token: string, input: KnowledgeSearchRequest) {
    return request<KnowledgeSearchResponse>(`${KNOWLEDGE_BASES}/search`, {
      token,
      method: 'POST',
      json: input,
    })
  },

  searchMetrics(token: string, query: {
    range: SearchMetricRange; knowledgeBaseId?: string; multiOnly?: boolean; source?: SearchMetricSource
  }) {
    return request<SearchMetricsResponse>(`${KNOWLEDGE_BASES}/search/metrics`, { token, query })
  },
}
