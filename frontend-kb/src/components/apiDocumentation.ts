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
  permission: string
  id: string
  title: string
  description: string
  method: 'GET' | 'POST' | 'PUT' | 'DELETE'
  suffix?: string
  query?: Record<string, string | number>
  body?: Record<string, unknown>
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

export const apiBasePath = '/api/open/v1'

export function apiPath(endpoint: ApiEndpoint) {
  return apiBasePath + '/knowledge-bases' + (endpoint.suffix ?? '')
}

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
  indexedVersion: 1, latestVersion: 1, outdated: false, reviewState: 'PUBLISHED', priority: 0,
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
  indexedVersion: 1, latestVersion: 1, outdated: false,
  scoreDetails: { vector: 0.35, keyword: 0.31, title: 0.09, rankFusion: 0.17, titleBonus: 0, model: 0, manual: 0, action: null },
  score: 0.92, ranks: { BODY: 1, VECTOR: 1 }, context: [],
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
  { name: 'stage', type: '字符串', description: 'QUEUED 排队、PARSING 解析、CHUNKING 切片、EMBEDDING 向量化、PUBLISHING 发布、COMPLETED 完成、FAILED 失败、PAUSED 已暂停、CANCELLED 已取消。' },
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
  { name: 'format', type: '字符串', description: '文档格式，支持 TXT、MARKDOWN、DOC、DOCX、PPT、PPTX、CSV、JSON、XML、HTML、XLS、XLSX、PDF、PNG 和 JPEG（.jpg 或 .jpeg）。' },
  { name: 'sizeBytes', type: '整数', description: '文件大小，单位为字节。' },
  { name: 'status', type: '字符串', description: '最新一轮任务状态。PENDING 待索引、PROCESSING 处理中、READY 已完成、FAILED 失败。' },
  { name: 'createdAt', type: '日期时间', description: '上传时间，采用 ISO 8601 格式。' },
  { name: 'indexAttempts', type: '整数', description: '本轮任务已领取的索引次数。手动重新提交后从 0 开始。' },
  { name: 'chunkCount', type: '整数或 null', description: '最近一次成功发布的切片数量。' },
  { name: 'indexedAt', type: '日期时间或 null', description: '最近一次成功发布时间，从未发布时为 null。重建期间保留上次时间。' },
  { name: 'indexedVersion', type: '整数或 null', description: '最近成功发布索引的原件版本。' },
  { name: 'latestVersion', type: '整数', description: '最新原件版本。' },
  { name: 'outdated', type: '布尔值', description: '当前检索仍在使用旧版本索引。' },
  { name: 'reviewState', type: '字符串', description: 'DRAFT 草稿、PENDING 待审核、REJECTED 已驳回、APPROVED 已通过待发布、PUBLISHED 允许发布或已发布、ARCHIVED 已归档。审核与索引进度独立。新原件审核期间仍可检索已发布的旧版本，归档后不再可见。' },
  { name: 'priority', type: '整数', description: '索引任务优先级，范围 -5 至 5，默认为 0。' },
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
  id: 'knowledge-bases-list', permission: 'open:kb:list', title: '列出可访问的知识库', method: 'GET', query: pageQuery,
  description: '分页返回已授权且已开启对外访问的知识库。列表只包含标识和名称，配置可通过详情接口获取。',
  requestFields: paging, responseFields: [pageSchema, { name: 'records 单项', fields: libraryFields }],
  response: { status: 200, data: paginated(libraryRecord), message: '查询成功' },
}

export const searchEndpoint: ApiEndpoint = {
  id: 'search-knowledge-base', permission: 'open:search', title: '检索知识库', method: 'POST', suffix: '/search',
  description: '对一个或多个已授权且对外开放的知识库执行混合检索，合并、重排和去重后返回全局 TopK。启用缓存时，相同知识库版本、问题和 topK 在有效期内复用结果。任一知识库无权访问时，整个请求返回 HTTP 404。',
  body: { knowledgeBaseIds: [knowledgeBaseId, secondKnowledgeBaseId], question: '如何配置通知？', topK: 5,
    strategy: { mode: 'HYBRID', contextWindow: 1, minScore: 0.2 }, filters: { formats: ['MARKDOWN', 'PDF'] } },
  requestFields: [
    { name: 'knowledgeBaseIds', type: 'UUID 数组', description: '推荐字段，填写一个或多个知识库标识，与 knowledgeBaseId 二选一。' },
    { ...knowledgeIdField, required: false, description: '兼容原单库请求，与 knowledgeBaseIds 二选一。' },
    { name: 'question', type: '字符串', required: true, description: '问题不能为空，最多 1200 个 Unicode 码点。expr: 启用标题或正文精确匹配，可用双引号、括号、NOT、AND、OR 和 - 排除词，英文忽略大小写，采用 NFKC 归一化。优先级为 NOT、AND、OR，空格表示 AND。示例 expr:"PVE 9" AND (i915 OR vfio-pci) NOT test。此模式跳过同义词扩展与改写。' },
    { name: 'topK', type: '整数', description: '最多返回的结果数，1 至 20，优先于 strategy.topK。省略时依次继承应用及知识库配置。' },
    { name: 'strategy', type: '对象', description: '临时覆盖策略。mode 支持 HYBRID、KEYWORD、VECTOR。minScore 为 0 至 1，contextWindow 为 0 至 5。支持 topK、deduplicate、rerankModel（LOCAL 或 RRF）和 0 至 100 的 vectorWeight、keywordWeight、titleWeight。' },
    { name: 'filters', type: '对象', description: '可选 documentIds、tags、formats 数组、文档加入时间 from（含）、to（不含，ISO 8601）及 metadata 属性对象。数组内任一匹配，跨字段和属性键值同时匹配，最多 32 个属性。' },
  ],
  responseFields: [
    { name: 'data', fields: [
      { name: 'records', type: '数组', description: '命中的切片，按综合相关性降序排列。' },
      { name: 'requestId', type: 'UUID', description: '本次检索标识。' },
      { name: 'elapsedMs', type: '整数', description: '检索耗时，单位毫秒。' },
      { name: 'cache', type: '字符串', description: '缓存使用状态。' },
      { name: 'libraries', type: '数组', description: '各库的命中状态、数量与实际检索策略。' },
      { name: 'diagnostics', type: '数组', description: '召回通道、模型、候选数量与耗时。' },
      { name: 'trace', type: '数组', description: '问题改写、融合、重排与上下文等阶段的模型、候选数和耗时。' },
    ] },
    { name: 'records 单项', fields: [
      { name: 'chunkId', type: 'UUID', description: '命中的切片标识。' },
      ...chunkFields.filter(field => field.name !== 'id' && field.name !== 'createdAt'),
      { name: 'fileName', type: '字符串', description: '来源文档文件名。' },
      { name: 'knowledgeBaseId', type: 'UUID', description: '来源知识库标识。' },
      { name: 'knowledgeBaseName', type: '字符串', description: '来源知识库名称。' },
      { name: 'similarity', type: '数值', description: '向量余弦相似度，范围 −1 至 1，未计算向量时为 0。' },
      { name: 'score', type: '数值', description: '综合相关性得分。' },
      ...documentFields.filter(field => ['indexedVersion', 'latestVersion'].includes(field.name)),
      { name: 'outdated', type: '布尔值', description: '命中的是旧版切片或无法确认原件版本时为 true。' },
      { name: 'scoreDetails', type: '对象或 null', description: '各分项已包含权重。vector、keyword、title、rankFusion、titleBonus、model、manual 分别表示向量、正文、标题、名次融合、标题奖励、模型和人工干预的分值，相加为 score。action 为 PIN 置顶、DEMOTE 降权或 null。' },
      { name: 'ranks', type: '对象', description: '各召回通道的排名，从 1 开始。' },
      { name: 'context', type: '数组', description: '同文档内前后切片，不含当前切片。没有查看文档权限时返回空数组。' },
    ] },
  ],
  response: { status: 200, data: { records: [searchRecord], requestId: '7fca65bc-34f5-439b-8639-c90d4b23bbfb', elapsedMs: 51,
    cache: 'MISS', libraries: [{ knowledgeBaseId, name: libraryRecord.name, status: 'HIT', matches: 1 },
      { knowledgeBaseId: secondKnowledgeBaseId, name: '常见问题', status: 'EMPTY', matches: 0 }],
    diagnostics: [{ channel: 'BODY', knowledgeBaseIds: [knowledgeBaseId], count: 1, elapsedMs: 2.8 }] }, message: '检索成功' },
}

const tableGroup:ApiGroup = {
  id:'tables',title:'结构化表格',description:'使用有检索、文档读取权限的知识库。按工作表和表头查询 Excel 原表。',
  endpoints:[{
    id:'table-query',permission:'open:table:query',method:'POST',suffix:'/tables/query',title:'筛选、统计与对照',
    description:'在 XLS 或 XLSX 中按字段名或列字母查询。显式参数优先于问题推断，明细与分组分别分页，汇总覆盖所有匹配行。',
    body:{knowledgeBaseId,documentId,headerRow:1,groupBy:'商品',aggregate:'SUM',metric:'金额',sortBy:'VALUE',descending:true,page:1,size:20},
    requestFields:[knowledgeIdField,documentIdField,
      {name:'sheetName',type:'字符串',description:'默认首张可见工作表。'},
      {name:'headerRow',type:'整数',description:'从 1 开始，0 表示无表头，省略则自动识别。'},
      {name:'question',type:'字符串',description:'可选中文问题，如“按商品统计金额”。'},
      {name:'columns',type:'字符串数组',description:'选择显示列，默认前 64 个有数据的列。'},
      {name:'filters',type:'对象数组',description:'最多 8 个条件，均须满足。每项填 column、operator、value。支持 EQ、NE、CONTAINS、GT、GTE、LT、LTE、MONTH、EMPTY、NOT_EMPTY。'},
      {name:'groupBy',type:'字符串',description:'分组列，可用 MONTH:下单时间 按月分组。'},
      {name:'aggregate',type:'字符串',description:'COUNT、DISTINCT、SUM、AVG、MIN、MAX、RATE。只填分组时默认按行计数。'},
      {name:'metric',type:'字符串',description:'统计列，COUNT 可省略。'},
      {name:'rateValue',type:'字符串',description:'RATE 计算列值等于该值的行占比，单位为百分比。'},
      {name:'sortBy',type:'字符串',description:'排序列，按统计值排序填 VALUE。'},
      {name:'descending',type:'布尔',description:'降序，默认 false。'},
      {name:'key',type:'字符串',description:'对比用唯一键列，默认为首个可见列。'},
      {name:'compare',type:'对象',description:'同库基准表的 documentId，可附带 sheetName、headerRow、key。对比与聚合互斥。'},
      {name:'differencesOnly',type:'布尔',description:'仅返回有变化的行。'}, ...paging],
    responseFields:[{name:'data',fields:[
      {name:'sheets / sheetName / comparisonSheets',type:'工作表',description:'可见工作表、当前表与基准表列表。'},
      {name:'headerRow / columns',type:'表头',description:'表头行与各字段的 key 列字母、label 表头、type 数据类型。'},
      {name:'plan / warnings',type:'执行说明',description:'实际生效的条件与表头、类型、公式提示。'},
      {name:'matchedRows / rows',type:'行数 / 分页',description:'明细包含 documentId、sheetName、cellRange、rowNumber、cells 及对照时的 comparison。'},
      {name:'groups',type:'分页',description:'每组的 group、十进制字符串 value、行数 count、参与统计行数 included 与首条贡献行的 cellRange。'},
      {name:'summary',type:'对象',description:'total 总体统计及 added、changed、removed、unchanged 对照行数。'},
    ]}],response:{status:200,message:'查询成功',data:{
      sheets:['明细'],sheetName:'明细',comparisonSheets:[],headerRow:1,columns:[{key:'A',label:'商品',type:'TEXT'},{key:'B',label:'金额',type:'NUMBER'}],
      plan:{filters:[],groupBy:'A',aggregate:'SUM',metric:'B',rateValue:null,sortBy:'VALUE',descending:true},matchedRows:1,
      rows:{...pageQuery,total:1,records:[{documentId,sheetName:'明细',cellRange:'A2:B2',rowNumber:2,cells:{A:'文具',B:'25'},comparison:null}]},
      groups:{...pageQuery,total:1,records:[{group:'文具',value:'25',count:1,included:1,cellRange:'A2:B2'}]},
      summary:{total:{group:'合计',value:'25',count:1,included:1,cellRange:'A2:B2'},added:0,changed:0,removed:0,unchanged:0},warnings:[],
    }},
  }],
}

const importId='f4cd9c63-bf03-4c83-a882-23de207bdd20'
const batchFields:ApiSchema[] = [
  {name:'导入批次',fields:[
    {name:'importId',type:'UUID',description:'本应用创建的导入批次。'},
    knowledgeIdField,
    {name:'documents',type:'数组',description:'按上传顺序列出文档元数据和各自进度。'},
  ]},
  {name:'documents 单项',fields:documentFields}, indexProgressSchema
]
const batchRecord={importId,knowledgeBaseId,documents:[{...documentRecord,status:'PENDING',indexProgress:queuedIndexProgress,
  chunkCount:null,indexedAt:null,indexedVersion:null,indexAttempts:0}]}

export const apiGroups: ApiGroup[] = [
  {
    id: 'knowledge-bases', title: '知识库', description: '知识库是文档上传、切片和检索的访问范围。', endpoints: [
      catalogEndpoint,
      {
        id: 'knowledge-bases-create', permission: 'open:kb:create', title: '创建知识库', method: 'POST', body: { name: libraryRecord.name },
        description: '应用须获建库权限。新库默认开启对外访问，并自动绑定当前应用。可用操作受账号授权限制。省略的索引设置使用服务端默认值。',
        requestFields: [nameField, ...indexingFields], responseFields: [librarySchema],
        response: { status: 201, data: libraryDetail, message: '知识库创建成功' },
      },
      {
        id: 'knowledge-bases-detail', permission: 'open:kb:detail', title: '查询知识库详情', method: 'GET', suffix: '/detail', query: { knowledgeBaseId },
        description: '查询一个可访问的知识库及其当前生效的索引设置。', requestFields: [knowledgeIdField], responseFields: [librarySchema],
        response: { status: 200, data: libraryDetail, message: '知识库详情查询成功' },
      },
      {
        id: 'knowledge-bases-update', permission: 'open:kb:update', title: '更新知识库', method: 'PUT', body: { knowledgeBaseId, name: '产品使用手册（修订版）' },
        description: '更新名称或索引配置，省略的配置保留当前值。开放请求体不允许设置 enabled。改变模型设置后，只有与当前模型相容的索引参与检索。',
        requestFields: [knowledgeIdField, { ...nameField, required: false }, ...indexingFields], responseFields: [librarySchema],
        response: { status: 200, data: { ...libraryDetail, name: '产品使用手册（修订版）' }, message: '知识库修改成功' },
      },
      {
        id: 'knowledge-bases-delete', permission: 'open:kb:delete', title: '删除知识库', method: 'DELETE', query: { knowledgeBaseId },
        description: '删除知识库、库内文档引用、切片及应用授权。所属账号仍可管理原文件。', requestFields: [knowledgeIdField], responseFields: [],
        response: { status: 200, data: null, message: '知识库删除成功' },
      },
    ],
  },
  {
    id: 'documents', title: '文档', description: '上传后异步建立索引。通过文档详情读取 status，等到 READY 后即可查看切片和检索。', endpoints: [
      {
        id: 'documents-upload', permission: 'open:document:upload', title: '上传文档', method: 'POST', suffix: '/documents', form: { knowledgeBaseId, file: '@./产品使用手册.md' },
        description: '支持 UTF-8 的 TXT、Markdown、CSV、JSON、XML、HTML、未加密的 DOC、DOCX、PPT、PPTX、XLS、XLSX，以及 PDF、PNG 和 JPEG（.jpg 或 .jpeg）。扫描 PDF 和图片需服务端启用 OCR 才能提取文字。可选请求头 Idempotency-Key 允许 1 至 128 位字母、数字与 _ . : -。同一应用在同一库内以相同键重试时，文件名、内容和切片参数须一致，返回原文档的最新状态。删除该文档后可重新使用此键。',
        requestFields: [knowledgeIdField,
          { name: 'file', type: '二进制文件', required: true, description: '上传的原始文件。使用 multipart/form-data，curl 的 -F 会生成包含分隔符的请求头。' },
          ...indexingFields.slice(-2).map(field => ({ ...field, description: `${field.description} 省略时沿用知识库的配置。` })),
        ],
        responseFields: [{ name: 'data 文档', fields: documentFields }, indexProgressSchema],
        response: { status: 201, data: { ...documentRecord, status: 'PENDING', indexAttempts: 0, chunkCount: null, indexedAt: null, indexedVersion: null, indexProgress: queuedIndexProgress }, message: '文档上传成功' },
      },
      {
        id:'documents-import', permission:'open:document:import + open:document:upload',method:'POST',title:'批量上传文档',
        suffix:'/documents/imports',form:{knowledgeBaseId,files:'@./sample.txt'},
        description:'按文件逐项重复 files 字段。整个批次在同一事务内入库，提交成功后各自异步索引。上传总大小不得超过服务器上限。',
        requestFields:[knowledgeIdField,{name:'files',type:'文件数组',description:'1 至 20 个非空文件，使用 multipart/form-data。',required:true},
          ...indexingFields.slice(-2)],
        responseFields:batchFields,response:{status:202,data:batchRecord,message:'批量导入已提交'},
      },
      {
        id:'documents-import-progress',permission:'open:document:import + open:document:detail',method:'GET',title:'查询批量导入进度',
        suffix:'/documents/imports',query:{knowledgeBaseId,importId},description:'批次保留 32 天，建议每 30 秒轮询。需对所有文档仍有读取权限。',
        requestFields:[knowledgeIdField,{name:'importId',type:'UUID',description:'提交导入时返回的批次标识。',required:true}],
        responseFields:batchFields,response:{status:200,data:{...batchRecord,documents:[documentRecord]},message:'查询成功'},
      },
      {
        id:'document-changes',permission:'open:changes',method:'GET',title:'增量读取文档变更',
        suffix:'/changes',query:{knowledgeBaseId,cursor:0,size:20},
        description:'首次不传 cursor 只取进度，再全量同步。后续使用 nextCursor 拉取变化，按文档标识重新取详情或移除引用。游标超过保留期或权限范围变更后请重新全量同步。',
        requestFields:[knowledgeIdField,{name:'cursor',type:'整数',description:'从返回的 nextCursor 继续。省略时只取当前进度。'},
          {name:'size',type:'整数',description:'每批上限 1 至 100，默认 20。'}],
        responseFields:[{name:'增量片段',fields:[
          {name:'records',type:'数组',description:'每项包含 cursor、documentId、kind 和 changedAt。INSERT 表示新增，UPDATE 表示更新，DELETE 表示解除引用。'},
          {name:'nextCursor',type:'整数',description:'下次读取的起点。'},
          {name:'hasMore',type:'布尔值',description:'是否还有后续事件。'}]}],
        response:{status:200,data:{records:[{cursor:1,documentId,kind:'INSERT',changedAt:time}],nextCursor:1,hasMore:false},message:'查询成功'},
      },
      {
        id:'knowledge-health',permission:'open:health',title:'检查知识库状态',method:'GET',suffix:'/health',
        query:{knowledgeBaseId,probe:'false'},description:'查看已授权范围的索引情况和向量扩展状态。主动探测需要同时授予检索权限并占用一次检索额度。',
        requestFields:[knowledgeIdField,{name:'probe',type:'布尔值',description:'传 true 检查向量模型，默认不发起模型调用。'}],
        responseFields:[{name:'服务状态',fields:[
          {name:'version',type:'字符串',description:'开放接口主版本。'},
          {name:'vectorStore',type:'布尔值',description:'向量扩展是否已安装。'},
          {name:'embedding',type:'布尔值或 null',description:'向量模型探测结果，未探测为空。'},
          {name:'indexed / pending / failed',type:'整数',description:'有效且已发布的文档数、排队和处理中的文档数、失败数。重建可能重复计入不同指标。'}]}],
        response:{status:200,data:{version:'v1',vectorStore:true,embedding:null,indexed:1,pending:0,failed:0},message:'查询成功'},
      },
      {
        id: 'documents-list', permission: 'open:document:list', title: '列出文档', method: 'GET', suffix: '/documents', query: { knowledgeBaseId, ...pageQuery },
        description: '按应用文档白名单分页查询可见文档及其索引状态。', requestFields: [knowledgeIdField, ...paging],
        responseFields: [pageSchema, { name: 'records 单项', fields: documentFields }, indexProgressSchema],
        response: { status: 200, data: paginated(documentRecord), message: '文档列表查询成功' },
      },
      {
        id: 'documents-detail', permission: 'open:document:detail', title: '查询文档详情', method: 'GET', suffix: '/documents/detail', query: { knowledgeBaseId, documentId },
        description: '通过 indexProgress 查询索引进度。DRAFT 和 PENDING 审核状态需等待平台提交或审批。任务状态 PENDING 或 PROCESSING 时可每 30 秒轮询，PAUSED 阶段或 READY、FAILED 时停止。失败原因可从 indexError 查看。',
        requestFields: [knowledgeIdField, documentIdField], responseFields: [{ name: 'data 文档', fields: documentFields }, indexProgressSchema],
        response: { status: 200, data: documentRecord, message: '文档详情查询成功' },
      },
      {
        id: 'documents-reindex', permission: 'open:document:reindex', title: '重试或重建索引', method: 'POST', suffix: '/documents/reindex', body: { knowledgeBaseId, documentId },
        description: '为 READY 或 FAILED 文档提交异步任务，沿用文档已保存的模型和切片参数。通过文档详情查看新任务的进度和失败原因。上次发布的切片在成功替换前仍可查询。',
        requestFields: [knowledgeIdField, documentIdField], responseFields: [{ name: 'data 文档', fields: documentFields }, indexProgressSchema],
        response: { status: 202, data: { ...documentRecord, status: 'PENDING', indexAttempts: 0, indexProgress: queuedIndexProgress }, message: '索引任务已提交' },
      },
      {
        id: 'documents-delete', permission: 'open:document:delete', title: '删除文档', method: 'DELETE', suffix: '/documents', query: { knowledgeBaseId, documentId },
        description: '移除指定库中的文档引用及其切片。所属账号仍可管理原文件。', requestFields: [knowledgeIdField, documentIdField], responseFields: [],
        response: { status: 200, data: null, message: '文档删除成功' },
      },
    ],
  },
  {
    id: 'chunks', title: '切片', description: '查看索引生成的正文切片和标题路径。', endpoints: [
      {
        id: 'chunks-list', permission: 'open:chunk:list', title: '列出文档切片', method: 'GET', suffix: '/documents/chunks', query: { knowledgeBaseId, documentId, ...pageQuery },
        description: '按切片序号升序分页，查询最近一次成功发布的切片。文档从未发布索引时返回空页。', requestFields: [knowledgeIdField, documentIdField, ...paging],
        responseFields: [pageSchema, { name: 'records 单项', fields: chunkFields }],
        response: { status: 200, data: paginated(chunkRecord), message: '文档切片查询成功' },
      },
      {
        id: 'chunks-context', permission: 'open:chunk:context', title: '查询原文上下文', method: 'GET', suffix: '/documents/chunks/context',
        query: { knowledgeBaseId, documentId, chunkId, window: 2 },
        description: '需要查看文档权限。按序返回中心切片与前后文，跳过禁用片段。中心切片已替换或不可见时返回 404。',
        requestFields: [knowledgeIdField, documentIdField,
          { name: 'chunkId', type: 'UUID', required: true, description: '命中结果的 chunkId，或切片列表的 id。' },
          { name: 'window', type: '整数', description: '前后各自的最大切片数，0 至 5，默认 2。' }],
        responseFields: [{ name: 'data.chunks 单项', fields: chunkFields }],
        response: { status: 200, data: { knowledgeBaseId, documentId, chunkId, chunks: [chunkRecord] }, message: '查询成功' },
      },
    ],
  },
  { id: 'search', title: '检索', description: '使用自然语言问题找到相关的原文及其来源。', endpoints: [
    searchEndpoint,
    {
      id: 'search-batch', permission: 'open:search:batch', title: '批量检索', method: 'POST', suffix: '/search/batch',
      description: '每批最多 10 个问题，按提交顺序返回。执行前检查所有库的检索权限，任一问题失败则整个请求失败。批量按一次 HTTP 调用计入应用额度。',
      body: { queries: [searchEndpoint.body, { knowledgeBaseIds: [knowledgeBaseId], question: '如何关闭提醒？' }] },
      requestFields: [{ name: 'queries', type: '对象数组', required: true, description: '1 至 10 个独立检索请求，字段与单次检索相同。' }],
      responseFields: searchEndpoint.responseFields.map(item => ({ ...item, name: item.name === 'data' ? 'data 数组单项' : item.name })),
      response: { status: 200, data: [searchEndpoint.response.data, { records: [], elapsedMs: 13,
        requestId: '8687dfe5-b9a4-409a-8bd2-cebbdc539555', cache: 'MISS',
        libraries: [{ knowledgeBaseId, name: libraryRecord.name, status: 'NO_MATCH', matches: 0 }], diagnostics: [] }], message: '批量检索成功' },
    },
  ] },
  tableGroup,
]

export const apiErrors = [
  { status: 400, code: 1000, description: '请求格式、参数或配置无效。确认字段类型、必填项和页码范围。' },
  { status: 400, code: 3001, description: '知识库名称无效。去除首尾空白后须包含 1 至 100 个 Unicode 码点。' },
  { status: 400, code: 4001, description: '上传文件无效。检查文件是否为空，扩展名与文件内容是否匹配。' },
  { status: 401, code: 5002, description: '应用凭据无效。核对两个认证头、启用状态和密钥有效期，确认密钥未被轮换。' },
  { status: 403, code: 8001, description: '所属账号未获该接口授权，请联系管理员开通相应权限。' },
  { status: 403, code: 5004, description: '应用未获建库权限。' },
  { status: 404, code: 5006, description: '切片不存在或不可见，请重新检索。' },
  { status: 409, code: 5005, description: '相同上传幂等键对应的内容或参数发生变化。' },
  { status: 409, code: 8101, description: '知识库数量达到上限。' },
  { status: 409, code: 8102, description: '原文件数量达到上限。解除引用后，还需在所有文档中删除原件才能释放配额。' },
  { status: 413, code: 8103, description: '超过所属账号的单文件大小上限。' },
  { status: 409, code: 8104, description: '存储空间不足，原文件与历史版本共享存储额度。' },
  { status: 409, code: 8105, description: '已发布切片超出账号配额。' },
  { status: 409, code: 8106, description: '账号排队和处理中的任务达到上限，请等待现有任务完成。' },
  { status: 429, code: 8109, description: '今日检索次数达到上限。' },
  { status: 429, code: 8110, description: '今日 OCR 页数达到上限。' },
  { status: 429, code: 8301, description: '并发已满，请降低并行请求数并稍后重试。' },
  { status: 503, code: 8302, description: '并发控制服务暂不可用，请稍后重试。' },
  { status: 429, code: 5003, description: '超过应用或所属账号的每分钟或每日额度，等待下个 UTC 自然分钟或自然日再试。' },
  { status: 404, code: 3002, description: '知识库不存在、未授权或已关闭对外访问。使用当前应用重新查询知识库列表。' },
  { status: 404, code: 4003, description: '文档在指定知识库内不存在。核对知识库和文档标识。' },
  { status: 409, code: 1007, description: '检索模型配置与既有索引不匹配。核对模型供应商、名称和维度。' },
  { status: 409, code: 4005, description: '文档已有待处理或正在执行的索引任务。通过文档详情查询状态。' },
  { status: 413, code: 1008, description: '上传超过服务端限制。减小文件大小后再试。' },
  { status: 415, code: 1009, description: '请求媒体类型不受支持。JSON 接口使用 application/json，上传接口使用 multipart/form-data。' },
  { status: 415, code: 4002, description: '文档格式不受支持。使用 TXT、Markdown、DOC、DOCX、PPT、PPTX、CSV、JSON、XML、HTML、XLS、XLSX、PDF、PNG 或 JPEG（.jpg 或 .jpeg）。' },
  { status: 503, code: 1098, description: '应用认证或向量服务暂不可用。稍后重试。' },
]

export function formatRequest(endpoint: ApiEndpoint) {
  const query = endpoint.query ? `?${new URLSearchParams(Object.entries(endpoint.query).map(([key, value]) => [key, String(value)]))}` : ''
  const url = apiPath(endpoint) + query
  const lines = [
    `curl${endpoint.method === 'GET' ? '' : ` -X ${endpoint.method}`} "$JARVIS_BASE_URL${url}"`,
    '  -H "X-App-Id: $JARVIS_APP_ID"',
    '  -H "X-App-Key: $JARVIS_APP_KEY"',
  ]
  if (endpoint.body) {
    lines.push("  -H 'Content-Type: application/json'", `  --data '${JSON.stringify(endpoint.body, null, 2)}'`)
  }
  if (endpoint.form) {
    if (endpoint.id === 'documents-upload') lines.push("  -H 'Idempotency-Key: manual.20261226.v1'")
    for (const [field, value] of Object.entries(endpoint.form)) lines.push(`  -F '${field}=${value}'`)
  }
  return lines.join(' \\\n')
}

export function formatResponse(endpoint: ApiEndpoint) {
  return JSON.stringify({ data: endpoint.response.data, code: 200, message: endpoint.response.message }, null, 2)
}
