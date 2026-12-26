export interface ApiField {
  name: string
  type: string
  description: string
  required?: boolean
}

export interface ApiSchema {
  name: string
  fields: ApiField[]
}

export interface ApiEndpoint {
  id: string
  title: string
  description: string
  method: 'GET' | 'POST' | 'PUT' | 'DELETE'
  suffix?: string
  query?: Record<string, string | number>
  body?: Record<string, string | number | string[]>
  form?: Record<string, string | number>
  requestFields: ApiField[]
  responseFields: ApiSchema[]
  response: { status: 200 | 201 | 202; data: unknown; message: string }
}

interface ApiGroup {
  id: string
  title: string
  description: string
  endpoints: ApiEndpoint[]
}

export const apiBasePath = '/api/open/v1/knowledge-bases'

const knowledgeBaseId = '281f26d9-979f-4352-a723-3d95f53f3515'
const secondKnowledgeBaseId = '23bf32d8-4c55-4137-ac98-268e206daabe'
const documentId = '8b10b5eb-bcbc-44cc-88e5-8c92b66b5018'
const fileId = '91d9bc51-24e5-4895-8d95-84a5251c990c'
const chunkId = 'f5da9bc0-b11d-4f4a-8ed6-4f32acbda786'
const time = '2026-12-24T08:00:00Z'
const text = '在设置中打开通知，选择接收通知的渠道。'

const pageQuery = { page: 1, size: 20 }
const paging: ApiField[] = [
  { name: 'page', type: '整数', description: '页码，从 1 开始，默认 1。' },
  { name: 'size', type: '整数', description: '每页条数，范围 1 至 100，默认 20。' },
]

export const paginationFields: ApiField[] = [
  { name: 'records', type: '数组', description: '当前页的记录。没有匹配记录或超出末页时为空数组。' },
  { name: 'page', type: '整数', description: '当前页码。' },
  { name: 'size', type: '整数', description: '请求的每页条数。' },
  { name: 'total', type: '整数', description: '授权范围内的总记录数。' },
]

const pageSchema: ApiSchema = { name: 'data 分页结构', fields: paginationFields }
const knowledgeIdField: ApiField = { name: 'knowledgeBaseId', type: 'UUID', required: true, description: '目标知识库标识，可从知识库列表的 id 取得。' }
const documentIdField: ApiField = { name: 'documentId', type: 'UUID', required: true, description: '目标文档标识，可从上传结果或文档列表的 id 取得。' }
const nameField: ApiField = { name: 'name', type: '字符串', required: true, description: '知识库名称，去除首尾空白后须包含 1 至 100 个 Unicode 码点。' }

const indexingFields: ApiField[] = [
  { name: 'embeddingProvider', type: '字符串', description: '向量模型供应商，支持 ollama 和 openai-compatible。' },
  { name: 'embeddingModel', type: '字符串', description: '向量模型名称，须与服务端的模型连接配置匹配。' },
  { name: 'embeddingDimensions', type: '整数', description: '向量维度，范围 1 至 16000。' },
  { name: 'chunkSizeCharacters', type: '整数', description: '切片长度上限，至少为 1 个 Unicode 码点。' },
  { name: 'chunkOverlapCharacters', type: '整数', description: '重叠码点数，最小为 0，须小于切片长度上限。' },
]

const libraryRecord = { id: knowledgeBaseId, name: '产品使用手册' }
const libraryDetail = {
  ...libraryRecord, enabled: true, createdAt: time, updatedAt: time,
  embeddingProvider: 'ollama', embeddingModel: 'nomic-embed-text', embeddingDimensions: 768,
  chunkSizeCharacters: 1200, chunkOverlapCharacters: 180,
}
const documentRecord = {
  id: documentId, knowledgeBaseId, fileId, fileName: '产品使用手册.md', format: 'MARKDOWN', sizeBytes: 482,
  status: 'READY', createdAt: time, indexAttempts: 1, chunkCount: 1, indexedAt: '2026-12-24T08:00:04Z', indexError: null,
  indexProgress: { stage: 'COMPLETED', processedChunks: 1, totalChunks: 1, updatedAt: '2026-12-24T08:00:04Z' },
  embeddingProvider: libraryDetail.embeddingProvider, embeddingModel: libraryDetail.embeddingModel,
  embeddingDimensions: libraryDetail.embeddingDimensions, chunkSizeCharacters: libraryDetail.chunkSizeCharacters,
  chunkOverlapCharacters: libraryDetail.chunkOverlapCharacters,
}
const chunkRecord = { id: chunkId, documentId, chunkIndex: 0, content: text, headingPath: '设置 > 通知', createdAt: time }
const searchRecord = {
  chunkId, documentId, fileName: documentRecord.fileName, chunkIndex: 0, content: text, headingPath: '设置 > 通知', similarity: 0.872,
  knowledgeBaseId, knowledgeBaseName: libraryRecord.name,
}

const libraryFields: ApiField[] = [
  { name: 'id', type: 'UUID', description: '知识库标识。' },
  { name: 'name', type: '字符串', description: '知识库名称。' },
]
const librarySchema: ApiSchema = { name: 'data 知识库', fields: [
  ...libraryFields,
  { name: 'enabled', type: '布尔值', description: '是否对已授权应用开放，只能由平台账号修改。' },
  { name: 'createdAt', type: '日期时间', description: '创建时间，采用 ISO 8601 格式。' },
  { name: 'updatedAt', type: '日期时间', description: '最近修改时间，采用 ISO 8601 格式。' },
  ...indexingFields,
] }
const indexProgressSchema: ApiSchema = { name: 'indexProgress 索引进度', fields: [
  { name: 'stage', type: '字符串', description: 'QUEUED 排队、PARSING 解析、CHUNKING 切片、EMBEDDING 向量化、PUBLISHING 发布、COMPLETED 完成、FAILED 失败。' },
  { name: 'processedChunks', type: '整数', description: '本次尝试已向量化的切片数。重新排队时归零。' },
  { name: 'totalChunks', type: '整数或 null', description: '本次尝试切出的总数。切分完成前为空。' },
  { name: 'updatedAt', type: '日期时间或 null', description: '进度快照的更新时间，历史时间未知时为空。' },
] }
const queuedIndexProgress = { stage: 'QUEUED', processedChunks: 0, totalChunks: null, updatedAt: time }
const documentFields: ApiField[] = [
  { name: 'id', type: 'UUID', description: '知识库内的文档引用标识。' },
  { name: 'knowledgeBaseId', type: 'UUID', description: '所属知识库标识。' },
  { name: 'fileId', type: 'UUID', description: '引用的原文件标识。' },
  { name: 'fileName', type: '字符串', description: '原始文档文件名。' },
  { name: 'format', type: '字符串', description: '文档格式，支持 TXT、MARKDOWN、DOC、DOCX、XLS、XLSX 和 PDF。' },
  { name: 'sizeBytes', type: '整数', description: '文件大小，单位为字节。' },
  { name: 'status', type: '字符串', description: '最新一轮任务状态。PENDING 待索引、PROCESSING 处理中、READY 已完成、FAILED 失败。' },
  { name: 'createdAt', type: '日期时间', description: '上传时间，采用 ISO 8601 格式。' },
  { name: 'indexAttempts', type: '整数', description: '本轮任务已领取的索引次数。手动重新提交后从 0 开始。' },
  { name: 'chunkCount', type: '整数或 null', description: '最近一次成功发布的切片数量。' },
  { name: 'indexedAt', type: '日期时间或 null', description: '最近一次成功发布时间，从未发布时为 null。重建期间保留上次时间。' },
  { name: 'indexError', type: '字符串或 null', description: '最近一次索引失败的公开提示。' },
  { name: 'indexProgress', type: '对象', description: '当前索引任务的进度。发布成功时文档状态变为 READY。' },
  ...indexingFields.map(field => ({ ...field, type: `${field.type}或 null`, description: `${field.description} 历史文档可能为空。` })),
]
const chunkFields: ApiField[] = [
  { name: 'id', type: 'UUID', description: '切片标识。' },
  { name: 'documentId', type: 'UUID', description: '来源文档标识。' },
  { name: 'chunkIndex', type: '整数', description: '在当前文档中的切片序号，从 0 开始。' },
  { name: 'content', type: '字符串', description: '切片正文。' },
  { name: 'headingPath', type: '字符串或 null', description: '标题路径，Excel 切片取工作表名称，无标题时为空。' },
  { name: 'pageNumber', type: '整数', description: 'PDF 来源页码，从 1 开始，仅 PDF 切片返回。' },
  { name: 'sheetName', type: '字符串', description: 'Excel 来源工作表，仅 Excel 切片返回。' },
  { name: 'cellRange', type: '字符串', description: 'Excel 来源单元格范围，采用 A1 表示法，例如 A18:F20。' },
  { name: 'createdAt', type: '日期时间', description: '切片创建时间，采用 ISO 8601 格式。' },
]

function paginated(data: unknown) {
  return { records: [data], ...pageQuery, total: 1 }
}

export const catalogEndpoint: ApiEndpoint = {
  id: 'knowledge-bases-list', title: '列出可访问的知识库', method: 'GET', query: pageQuery,
  description: '分页返回已授权且已开启对外访问的知识库。列表只包含标识和名称，配置可通过详情接口获取。',
  requestFields: paging, responseFields: [pageSchema, { name: 'records 单项', fields: libraryFields }],
  response: { status: 200, data: paginated(libraryRecord), message: '查询成功' },
}

export const searchEndpoint: ApiEndpoint = {
  id: 'search-knowledge-base', title: '检索知识库', method: 'POST', suffix: '/search',
  description: '对一个或多个已授权且对外开放的知识库执行混合检索，合并、重排和去重后返回全局 TopK。启用缓存时，相同知识库版本、问题和 topK 在有效期内复用结果。任一知识库无权访问时，整个请求返回 HTTP 404。',
  body: { knowledgeBaseIds: [knowledgeBaseId, secondKnowledgeBaseId], question: '如何配置通知？', topK: 5 },
  requestFields: [
    { name: 'knowledgeBaseIds', type: 'UUID 数组', description: '推荐字段，填写一个或多个知识库标识，与 knowledgeBaseId 二选一。' },
    { ...knowledgeIdField, required: false, description: '兼容原单库请求，与 knowledgeBaseIds 二选一。' },
    { name: 'question', type: '字符串', required: true, description: '问题不能为空，最多 1200 个 Unicode 码点。' },
    { name: 'topK', type: '整数', description: '最多返回的结果数，范围 1 至 20，默认 5。' },
  ],
  responseFields: [
    { name: 'data', fields: [{ name: 'records', type: '数组', description: '命中的切片，按综合相关性降序排列。' }] },
    { name: 'records 单项', fields: [
      { name: 'chunkId', type: 'UUID', description: '命中的切片标识。' },
      ...chunkFields.filter(field => field.name !== 'id' && field.name !== 'createdAt'),
      { name: 'fileName', type: '字符串', description: '来源文档文件名。' },
      { name: 'knowledgeBaseId', type: 'UUID', description: '来源知识库标识。' },
      { name: 'knowledgeBaseName', type: '字符串', description: '来源知识库名称。' },
      { name: 'similarity', type: '数值', description: '问题和切片向量的余弦相似度，范围 −1 至 1。响应顺序由综合相关性决定。' },
    ] },
  ],
  response: { status: 200, data: { records: [searchRecord] }, message: '检索成功' },
}

export const apiGroups: ApiGroup[] = [
  {
    id: 'knowledge-bases', title: '知识库', description: '知识库是文档上传、切片和检索的访问范围。', endpoints: [
      catalogEndpoint,
      {
        id: 'knowledge-bases-create', title: '创建知识库', method: 'POST', body: { name: libraryRecord.name },
        description: '创建的知识库默认开启对外访问，只自动授权给当前应用。省略的索引设置使用服务端默认值。',
        requestFields: [nameField, ...indexingFields], responseFields: [librarySchema],
        response: { status: 201, data: libraryDetail, message: '知识库创建成功' },
      },
      {
        id: 'knowledge-bases-detail', title: '查询知识库详情', method: 'GET', suffix: '/detail', query: { knowledgeBaseId },
        description: '查询一个可访问的知识库及其当前生效的索引设置。', requestFields: [knowledgeIdField], responseFields: [librarySchema],
        response: { status: 200, data: libraryDetail, message: '知识库详情查询成功' },
      },
      {
        id: 'knowledge-bases-update', title: '更新知识库', method: 'PUT', body: { knowledgeBaseId, name: '产品使用手册（修订版）' },
        description: '更新名称或索引配置，省略的配置保留当前值。开放请求体不允许设置 enabled。改变模型设置后，只有与当前模型相容的索引参与检索。',
        requestFields: [knowledgeIdField, { ...nameField, required: false }, ...indexingFields], responseFields: [librarySchema],
        response: { status: 200, data: { ...libraryDetail, name: '产品使用手册（修订版）' }, message: '知识库修改成功' },
      },
      {
        id: 'knowledge-bases-delete', title: '删除知识库', method: 'DELETE', query: { knowledgeBaseId },
        description: '删除知识库、库内文档引用、切片及应用授权。所属账号仍可管理原文件。', requestFields: [knowledgeIdField], responseFields: [],
        response: { status: 200, data: null, message: '知识库删除成功' },
      },
    ],
  },
  {
    id: 'documents', title: '文档', description: '上传后异步建立索引。通过文档详情读取 status，等到 READY 后即可查看切片和检索。', endpoints: [
      {
        id: 'documents-upload', title: '上传文档', method: 'POST', suffix: '/documents', form: { knowledgeBaseId, file: '@./产品使用手册.md' },
        description: '支持 UTF-8 的 TXT、Markdown，未加密的 Word（DOC、DOCX）、Excel（XLS、XLSX）和带文本层的 PDF。单文件大小默认上限为 10 MB，上传成功后由后台索引。',
        requestFields: [knowledgeIdField,
          { name: 'file', type: '二进制文件', required: true, description: '上传的原始文件。使用 multipart/form-data，curl 的 -F 会生成包含分隔符的请求头。' },
          ...indexingFields.slice(-2).map(field => ({ ...field, description: `${field.description} 省略时沿用知识库的配置。` })),
        ],
        responseFields: [{ name: 'data 文档', fields: documentFields }, indexProgressSchema],
        response: { status: 201, data: { ...documentRecord, status: 'PENDING', indexAttempts: 0, chunkCount: null, indexedAt: null, indexProgress: queuedIndexProgress }, message: '文档上传成功' },
      },
      {
        id: 'documents-list', title: '列出文档', method: 'GET', suffix: '/documents', query: { knowledgeBaseId, ...pageQuery },
        description: '分页查询指定知识库中的全部文档及其索引状态。', requestFields: [knowledgeIdField, ...paging],
        responseFields: [pageSchema, { name: 'records 单项', fields: documentFields }, indexProgressSchema],
        response: { status: 200, data: paginated(documentRecord), message: '文档列表查询成功' },
      },
      {
        id: 'documents-detail', title: '查询文档详情', method: 'GET', suffix: '/documents/detail', query: { knowledgeBaseId, documentId },
        description: '通过 indexProgress 查询索引进度。PENDING 或 PROCESSING 时可每 30 秒轮询，READY 或 FAILED 时停止。失败原因可从 indexError 查看。',
        requestFields: [knowledgeIdField, documentIdField], responseFields: [{ name: 'data 文档', fields: documentFields }, indexProgressSchema],
        response: { status: 200, data: documentRecord, message: '文档详情查询成功' },
      },
      {
        id: 'documents-reindex', title: '重试或重建索引', method: 'POST', suffix: '/documents/reindex', body: { knowledgeBaseId, documentId },
        description: '为 READY 或 FAILED 文档提交异步任务，沿用文档已保存的模型和切片参数。通过文档详情查看新任务的进度和失败原因。上次发布的切片在成功替换前仍可查询。',
        requestFields: [knowledgeIdField, documentIdField], responseFields: [{ name: 'data 文档', fields: documentFields }, indexProgressSchema],
        response: { status: 202, data: { ...documentRecord, status: 'PENDING', indexAttempts: 0, indexProgress: queuedIndexProgress }, message: '索引任务已提交' },
      },
      {
        id: 'documents-delete', title: '删除文档', method: 'DELETE', suffix: '/documents', query: { knowledgeBaseId, documentId },
        description: '移除指定库中的文档引用及其切片。所属账号仍可管理原文件。', requestFields: [knowledgeIdField, documentIdField], responseFields: [],
        response: { status: 200, data: null, message: '文档删除成功' },
      },
    ],
  },
  {
    id: 'chunks', title: '切片', description: '查看索引生成的正文切片和标题路径。', endpoints: [
      {
        id: 'chunks-list', title: '列出文档切片', method: 'GET', suffix: '/documents/chunks', query: { knowledgeBaseId, documentId, ...pageQuery },
        description: '按切片序号升序分页，查询最近一次成功发布的切片。文档从未发布索引时返回空页。', requestFields: [knowledgeIdField, documentIdField, ...paging],
        responseFields: [pageSchema, { name: 'records 单项', fields: chunkFields }],
        response: { status: 200, data: paginated(chunkRecord), message: '文档切片查询成功' },
      },
    ],
  },
  { id: 'search', title: '检索', description: '使用自然语言问题找到相关的原文及其来源。', endpoints: [searchEndpoint] },
]

export const apiErrors = [
  { status: 400, code: 1000, description: '请求格式、参数或配置无效。确认字段类型、必填项和页码范围。' },
  { status: 400, code: 3001, description: '知识库名称无效。去除首尾空白后须包含 1 至 100 个 Unicode 码点。' },
  { status: 400, code: 4001, description: '上传文件无效。检查文件是否为空，扩展名与文件内容是否匹配。' },
  { status: 401, code: 5002, description: '应用凭据无效。核对两个凭据请求头和当前启用状态，确认密钥未被轮换。' },
  { status: 404, code: 3002, description: '知识库不存在、未授权或已关闭对外访问。使用当前应用重新查询知识库列表。' },
  { status: 404, code: 4003, description: '文档在指定知识库内不存在。核对知识库和文档标识。' },
  { status: 409, code: 1007, description: '检索模型配置与既有索引不匹配。核对模型供应商、名称和维度。' },
  { status: 409, code: 4005, description: '文档已有待处理或正在执行的索引任务。通过文档详情查询状态。' },
  { status: 413, code: 1008, description: '上传超过服务端限制。减小文件大小后再试。' },
  { status: 415, code: 1009, description: '请求媒体类型不受支持。JSON 接口使用 application/json，上传接口使用 multipart/form-data。' },
  { status: 415, code: 4002, description: '文档格式不受支持。使用 TXT、Markdown、DOC、DOCX、XLS、XLSX 或 PDF。' },
  { status: 503, code: 1098, description: '应用认证或向量服务暂不可用。稍后重试。' },
]

export function formatRequest(endpoint: ApiEndpoint) {
  const query = endpoint.query ? `?${new URLSearchParams(Object.entries(endpoint.query).map(([key, value]) => [key, String(value)]))}` : ''
  const url = `${apiBasePath}${endpoint.suffix ?? ''}${query}`
  const lines = [
    `curl${endpoint.method === 'GET' ? '' : ` -X ${endpoint.method}`} "$JARVIS_BASE_URL${url}"`,
    '  -H "X-App-Id: $JARVIS_APP_ID"',
    '  -H "X-App-Key: $JARVIS_APP_KEY"',
  ]
  if (endpoint.body) {
    lines.push("  -H 'Content-Type: application/json'", `  --data '${JSON.stringify(endpoint.body, null, 2)}'`)
  }
  if (endpoint.form) {
    for (const [field, value] of Object.entries(endpoint.form)) lines.push(`  -F '${field}=${value}'`)
  }
  return lines.join(' \\\n')
}

export function formatResponse(endpoint: ApiEndpoint) {
  return JSON.stringify({ data: endpoint.response.data, code: 200, message: endpoint.response.message }, null, 2)
}
