import { TableHead, TableRow, TableSettings, useDocumentTable } from './DocumentTable'
import { useCan } from '../access'
import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import {
  ChevronDown, ChevronLeft, ChevronRight, CircleAlert, CircleCheck, Clock3, FileText, Files,
  Link2, LoaderCircle, RefreshCw, Search, Unlink2, UploadCloud, X,
} from 'lucide-react'
import { api, ApiError, DOCUMENT_FORMAT_LABELS } from '../api'
import type {
  DocumentFormat, DocumentStatus, DocumentUploadOptions, KnowledgeDocumentChunkResponse, KnowledgeDocumentIndexProgress,
  KnowledgeDocumentResponse, PageResult,
} from '../api'
import { MetadataEditor, OnlineText } from './FlowPanels'
import { Modal } from './Dialogs'
import { FilePicker } from './FilePicker'
import { FileUploadPicker, useFileUploadQueue } from './FileUploadQueue'
import { formatDocumentSource } from './documentSource'
import './DocumentsPanel.css'
import { Eye } from 'lucide-react'
import { request, type KnowledgeBaseResponse } from '../api'
import { DocumentPreview } from './DocumentPreview'
import { SplitPreview, findDuplicate } from './FileTools'

function compatible(doc:KnowledgeDocumentResponse, library:KnowledgeBaseResponse) {
  return !doc.indexedAt || (doc.embeddingProvider===library.embeddingProvider && doc.embeddingModel===library.embeddingModel && doc.embeddingDimensions===library.embeddingDimensions)
}

export interface DocumentsPanelProps {
  library: KnowledgeBaseResponse
  token: string
  knowledgeBaseId: string
  selectedDocumentId: string | null
  onSelectDocument: (id: string | null) => void
  refreshKey?: number
  uploadRequest?: number
  onUploadRequestHandled?: () => void
  initialChunkIndex?: number
  onDocumentsChange?: () => void
}

const PAGE_SIZE = 20
const PAGE_SIZES = [10, 20, 50, 100]
const POLL_DELAY = 30_000
const FILE_ALREADY_LINKED = 4004
const INDEX_ALREADY_QUEUED = 4005
const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })
const statusDetails = {
  PENDING: { label: '等待索引', icon: Clock3 },
  PROCESSING: { label: '索引中', icon: LoaderCircle },
  READY: { label: '已就绪', icon: CircleCheck },
  FAILED: { label: '索引失败', icon: CircleAlert },
} satisfies Record<DocumentStatus, { label: string; icon: typeof Clock3 }>
const indexStageLabels = {
  QUEUED: '等待领取任务',
  PAUSED: '已暂停，可在任务中心继续',
  CANCELLED: '索引已取消',
  PARSING: '正在读取和解析文档',
  CHUNKING: '正在切分文档',
  EMBEDDING: '正在向量化',
  PUBLISHING: '正在发布索引',
  COMPLETED: '索引已发布',
  FAILED: '索引任务失败',
} satisfies Record<KnowledgeDocumentIndexProgress['stage'], string>

function isIndexing(status: DocumentStatus) {
  return status === 'PENDING' || status === 'PROCESSING'
}

function formatDate(value: string | null) {
  return value && !Number.isNaN(Date.parse(value)) ? dateFormat.format(new Date(value)) : '—'
}

function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : '操作未完成，请稍后重试'
}

function linkSummary(linked: number, existing: number) {
  const parts: string[] = []
  if (linked > 0) parts.push(`已引用 ${linked} 个文件`)
  if (existing > 0) parts.push(`${existing} 个文件已在本库`)
  return parts.join('，')
}

function scrollToElement(element: HTMLElement | null, block: ScrollLogicalPosition) {
  const behavior = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
  element?.scrollIntoView({ behavior, block })
}

function StatusLabel({ status, indexedAt, indexProgress }: Pick<KnowledgeDocumentResponse, 'status' | 'indexedAt' | 'indexProgress'>) {
  const { label, icon: Icon } = statusDetails[status]
  if (indexProgress?.stage === 'PAUSED' || indexProgress?.stage === 'CANCELLED') {
    return <span className="docs-status docs-status--pending">{indexProgress.stage==='PAUSED'?'已暂停':'已取消'}</span>
  }
  const rebuildLabels = { PENDING: '等待重建', PROCESSING: '重建中', READY: label, FAILED: '重建失败' }
  return <span className={`docs-status docs-status--${status.toLowerCase()}`}><Icon size={13} aria-hidden="true" />{indexedAt ? rebuildLabels[status] : label}</span>
}

function DocumentIndexProgress({ stage, processedChunks, totalChunks, updatedAt }: KnowledgeDocumentIndexProgress) {
  const percent = stage === 'COMPLETED' ? 100 : totalChunks && stage !== 'FAILED'
    ? Math.min(99, Math.floor(100 * processedChunks / totalChunks)) : null

  return <div className="docs-index-progress">
    <div className="docs-index-progress-summary" role="status">
      <strong>{indexStageLabels[stage]}</strong>
      {totalChunks !== null && <span>已向量化 {processedChunks} / {totalChunks} 个切片</span>}
      {percent !== null && <span className="docs-index-percent">{percent}%</span>}
    </div>
    {percent !== null && <progress aria-label="索引进度" max={100} value={percent} />}
    {updatedAt && <small>更新于 <time dateTime={updatedAt}>{formatDate(updatedAt)}</time></small>}
  </div>
}

function PageControls({ page, size, total, loading, onPage, onSize }: {
  page: number; size: number; total: number; loading: boolean; onPage: (page: number) => void
  onSize?: (size: number) => void
}) {
  const pageCount = Math.max(1, Math.ceil(total / size))
  return (
    <div className="docs-pagination">
      <span>共 {total} 条</span>
      <div className="docs-pages">
        {onSize && <label className="filter-field">每页条数
          <select value={size} onChange={event => onSize(Number(event.target.value))}>
            {PAGE_SIZES.map(option => <option key={option} value={option}>{option} 条</option>)}
          </select>
        </label>}
        <button type="button" className="docs-icon-button" aria-label="上一页" disabled={loading || page <= 1} onClick={() => onPage(page - 1)}>
          <ChevronLeft size={16} aria-hidden="true" />
        </button>
        <span aria-live="polite">{page} / {pageCount}</span>
        <button type="button" className="docs-icon-button" aria-label="下一页" disabled={loading || page >= pageCount} onClick={() => onPage(page + 1)}>
          <ChevronRight size={16} aria-hidden="true" />
        </button>
        {onSize && <form key={`${page}:${size}`} className="docs-page-jump" onSubmit={event => {
          event.preventDefault()
          const target = Number(new FormData(event.currentTarget).get('page'))
          if (Number.isInteger(target) && target >= 1 && target <= pageCount) onPage(target)
        }}>
          <label className="filter-field">页码<input type="number" name="page" min={1} max={pageCount} step={1} required
            defaultValue={page} disabled={loading || pageCount === 1} /></label>
          <button type="submit" className="docs-button docs-button--outline" disabled={loading || pageCount === 1}>跳转</button>
        </form>}
      </div>
    </div>
  )
}

export function DocumentsPanel(props: DocumentsPanelProps) {
  return <DocumentsWorkspace key={props.knowledgeBaseId} {...props} />
}

function DocumentsWorkspace({ token, library, knowledgeBaseId, selectedDocumentId, onSelectDocument,
  refreshKey, uploadRequest, onUploadRequestHandled, initialChunkIndex, onDocumentsChange }: DocumentsPanelProps) {
  const can = useCan()
  const batchAllowed = can('kb:rebuild') || can('document:delete')
  const [page, setPage] = useState(1)
  const layout = useDocumentTable('documents', token, can('kb:workspace'), () => setPage(1))
  const { ready, sortBy, sortOrder } = layout
  const [size, setSize] = useState(PAGE_SIZE)
  const [nameInput, setNameInput] = useState('')
  const [name, setName] = useState('')
  const [format, setFormat] = useState<DocumentFormat | ''>('')
  const [status, setStatus] = useState<DocumentStatus | ''>('')
  const [documents, setDocuments] = useState<PageResult<KnowledgeDocumentResponse> | null>(null)
  const [loading, setLoading] = useState(true)
  const [listError, setListError] = useState('')
  const [revision, setRevision] = useState(0)
  const [notice, setNotice] = useState('')
  const [uploadOpen, setUploadOpen] = useState(false)
  const [preview,setPreview]=useState<KnowledgeDocumentResponse>()
  const [checked,setChecked]=useState<string[]>([])
  const [applying,setApplying]=useState(false)
  useEffect(()=>setChecked([]),[page,size,name,status,format,sortBy,sortOrder])
  const chosen=documents?.records.filter(d=>checked.includes(d.id))??[]
  const pending=chosen.some(d=>isIndexing(d.status))
  async function batch(action:'REINDEX'|'RETRY'|'UNLINK'){
    const ids=chosen.filter(d=>action!=='RETRY'||d.status==='FAILED').map(d=>d.id)
    if(!ids.length||applying)return
    if(action==='UNLINK'&&!confirm(`确认移除 ${ids.length} 份文档的引用和索引？原文件仍会保留。`))return
    setApplying(true);setListError('');setNotice('')
    try{
      if(action==='UNLINK'&&can('kb:trash'))await request('/workspace/trash',{token,method:'POST',json:{kind:'DOCUMENT',knowledgeBaseId,ids}})
      else await request('/knowledge-bases/documents/batch',{token,method:'POST',json:{action,knowledgeBaseId,ids}})
      setChecked([])
      setNotice(action==='UNLINK'?`已移除 ${ids.length} 份文档的引用`:`已提交 ${ids.length} 份文档的索引任务`)
      if(action==='UNLINK'&&selectedDocumentId&&ids.includes(selectedDocumentId))onSelectDocument(null)
      setRevision(v=>v+1);onDocumentsChange?.()
    }catch(e){setListError(errorMessage(e))}finally{setApplying(false)}
  }
  const uploadQueue = useFileUploadQueue()
  const [linkOpen, setLinkOpen] = useState(false)
  const [unlinkTarget, setUnlinkTarget] = useState<KnowledgeDocumentResponse | null>(null)
  const uploadForm = useRef<HTMLDivElement>(null)
  const lastUploadRequest = useRef(0)
  const isMounted = useRef(false)
  const filtered = Boolean(name || format || status)
  const shouldPoll = Boolean(status) || (documents?.records.some(document => isIndexing(document.status)) ?? false)

  useEffect(() => {
    isMounted.current = true
    return () => { isMounted.current = false }
  }, [])

  useEffect(() => {
    let active = true
    setLoading(true)
    setListError('')
    if (!ready) return
    void api.listDocuments(token, knowledgeBaseId, {
      sortBy, sortOrder,
      page, size, name: name || undefined, format: format || undefined, status: status || undefined,
    }).then(response => {
      if (!active) return
      const lastPage = Math.max(1, Math.ceil(response.total / response.size))
      if (response.page > lastPage) setPage(lastPage)
      else setDocuments(response)
    }).catch(error => {
      if (active) setListError(errorMessage(error))
    }).finally(() => {
      if (active) setLoading(false)
    })
    return () => { active = false }
  }, [token, knowledgeBaseId, page, size, name, format, status, revision, refreshKey, ready, sortBy, sortOrder])

  useEffect(() => {
    if (!shouldPoll || loading || listError) return
    const timer = window.setTimeout(() => setRevision(value => value + 1), POLL_DELAY)
    return () => window.clearTimeout(timer)
  }, [shouldPoll, loading, listError, revision])

  useEffect(() => {
    const request = uploadRequest ?? 0
    if (lastUploadRequest.current === request) return
    lastUploadRequest.current = request
    if (request > 0) {
      setUploadOpen(true)
      scrollToElement(uploadForm.current, 'nearest')
      uploadForm.current?.focus({ preventScroll: true })
      onUploadRequestHandled?.()
    }
  }, [uploadRequest, onUploadRequestHandled])

  function closeUpload() {
    uploadQueue.clear()
    setUploadOpen(false)
  }

  function clearFilters() {
    if (filtered) setDocuments(null)
    setNameInput('')
    setName('')
    setFormat('')
    setStatus('')
    setPage(1)
  }

  function uploaded(batch: KnowledgeDocumentResponse[]) {
    if (!isMounted.current) return
    setNotice(batch.length === 1 ? `已上传 ${batch[0].fileName}` : `已上传 ${batch.length} 份文档`)
    setPage(1)
    setRevision(value => value + 1)
    onDocumentsChange?.()
  }

  function linkedFiles(linked: number, existing: number, failed: number) {
    if (!isMounted.current) return
    if (linked + existing > 0) {
      setPage(1)
      setRevision(value => value + 1)
      onDocumentsChange?.()
    }
    if (failed === 0) {
      setLinkOpen(false)
      setNotice(linkSummary(linked, existing))
    }
  }

  function unlinked(document: KnowledgeDocumentResponse) {
    if (!isMounted.current) return
    setUnlinkTarget(null)
    setNotice(`已移除 ${document.fileName} 的引用`)
    if (selectedDocumentId === document.id) onSelectDocument(null)
    setRevision(value => value + 1)
    onDocumentsChange?.()
  }

  return (
    <div className="docs-workspace">
      <div className="docs-card docs-list-card">
        <header className="docs-card-head">
          <div>
            <h2>知识库文档</h2>
            {documents && <p>{filtered ? `匹配 ${documents.total} 份文档` : `${documents.total} 份文档`}</p>}
          </div>
          <div className="docs-actions">
            <TableSettings layout={layout}/>
            <button type="button" className="docs-icon-button" title="刷新文档" aria-label="刷新文档"
              disabled={loading} onClick={() => setRevision(value => value + 1)}>
              <RefreshCw size={16} aria-hidden="true" />
            </button>
            {can('document:upload') && <><button type="button" className="docs-button docs-button--outline" onClick={() => setLinkOpen(true)}>
              <Link2 size={16} aria-hidden="true" />引用已有文件
            </button>
            <button type="button" className="docs-button docs-button--primary" aria-expanded={uploadOpen}
              disabled={uploadQueue.busy} onClick={() => { if (uploadOpen) closeUpload(); else setUploadOpen(true) }}>
              <UploadCloud size={16} aria-hidden="true" />上传文档
            </button></>}
          </div>
        </header>

        <form className="docs-filters" role="search" aria-label="筛选知识库文档" onSubmit={event => {
          event.preventDefault()
          const term = nameInput.trim()
          if (term !== name) setDocuments(null)
          setName(term)
          setPage(1)
        }}>
          <label className="quick-input"><Search size={17} aria-hidden="true" />
            <input type="search" aria-label="搜索文档名称" placeholder="按名称搜索文档" value={nameInput}
              onChange={event => setNameInput(event.target.value)} />
          </label>
          <label className="filter-field">文档格式
            <select value={format} onChange={event => {
              setDocuments(null); setFormat(event.target.value as DocumentFormat | ''); setPage(1)
            }}>
              <option value="">全部格式</option>
              {Object.entries(DOCUMENT_FORMAT_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </label>
          <label className="filter-field">索引状态
            <select value={status} onChange={event => {
              setDocuments(null); setStatus(event.target.value as DocumentStatus | ''); setPage(1)
            }}>
              <option value="">全部状态</option>
              {Object.entries(statusDetails).map(([value, { label }]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </label>
          <button type="submit" className="button secondary">搜索</button>
          {(filtered || nameInput) && <button type="button" className="text-button" onClick={clearFilters}>清除筛选</button>}
        </form>

        <div ref={uploadForm} className="docs-upload-anchor" tabIndex={-1}>
          {can('document:upload') && uploadOpen && <UploadForm token={token} knowledgeBaseId={knowledgeBaseId}
            queue={uploadQueue} onClose={closeUpload} onUploaded={uploaded} />}
        </div>

        {notice && <div className="docs-message docs-message--success" role="status"><CircleCheck size={16} aria-hidden="true" />{notice}
          <button type="button" className="docs-icon-button" aria-label="关闭提示" onClick={() => setNotice('')}><X size={15} aria-hidden="true" /></button>
        </div>}
        {listError && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{listError}
          <button type="button" className="docs-button docs-button--plain" onClick={() => setRevision(value => value + 1)}>重试</button>
        </div>}

        {chosen.length>0&&<div className="ws-row ws-batch">
          <strong>已选 {chosen.length} 份</strong>
          {can('kb:rebuild') && <><button className="text-button" type="button" disabled={applying||pending} onClick={()=>void batch('REINDEX')}>批量重建</button>
          <button className="text-button" type="button" disabled={applying||!chosen.some(d=>d.status==='FAILED')} onClick={()=>void batch('RETRY')}>重试失败项</button></>}
          {can('document:delete') && <button className="text-button ws-error" type="button" disabled={applying} onClick={()=>void batch('UNLINK')}>移除引用</button>}
          <button className="text-button" type="button" onClick={()=>setChecked([])}>取消选择</button>
        </div>}
        <div aria-busy={loading}>
          {documents && documents.records.length > 0 ? (
            <div className="docs-table-scroll">
              <table className="docs-table dt-table" style={{ minWidth: layout.width }}>
                <TableHead layout={layout}><input type="checkbox" disabled={!batchAllowed} aria-label="全选本页" checked={chosen.length===documents.records.length}
                  onChange={e=>setChecked(e.target.checked?documents.records.map(d=>d.id):[])}/></TableHead>
                <tbody>{documents.records.map(document => (
                  <TableRow layout={layout} key={document.id} className={selectedDocumentId === document.id ? 'docs-row-selected' : undefined}>
                    <td><input type="checkbox" disabled={!batchAllowed} aria-label={'选择 '+document.fileName} checked={checked.includes(document.id)} onChange={e=>
                      setChecked(e.target.checked?[...checked,document.id]:checked.filter(id=>id!==document.id))}/></td>
                    <td><button type="button" className="docs-file-name" onClick={() => onSelectDocument(document.id)}
                      aria-current={selectedDocumentId === document.id ? 'true' : undefined} title={document.fileName}>
                      <span className="docs-file-icon"><FileText size={17} aria-hidden="true" /></span>
                      <span className="docs-file-label">{document.fileName}</span>
                    </button></td>
                    <td>{document.format === 'MARKDOWN' ? 'MD' : document.format}</td>
                    <td>{formatBytes(document.sizeBytes)}</td>
                    <td>{document.chunkCount??'—'}</td>
                    <td>{compatible(document,library)?<StatusLabel indexProgress={document.indexProgress} status={document.status} indexedAt={document.indexedAt} />:
                      <span className="ws-error" title="当前模型与已发布索引不兼容，请执行整库重建">模型不兼容</span>}</td>
                    <td>{formatDate(document.createdAt)}</td>
                    <td>{can('document:download') && <button type="button" className="docs-icon-button" title="预览原文" aria-label={'预览 '+document.fileName}
                      onClick={()=>setPreview(document)}><Eye size={16}/></button>}
                      {can('document:delete') && <button type="button" className="docs-icon-button docs-icon-button--delete" title="移除引用"
                      aria-label={`移除 ${document.fileName} 的引用`} onClick={() => setUnlinkTarget(document)}><Unlink2 size={16} aria-hidden="true" /></button>}</td>
                  </TableRow>
                ))}</tbody>
              </table>
            </div>
          ) : loading ? <div className="docs-empty" role="status"><LoaderCircle className="docs-spin" size={23} />加载文档中</div>
            : !listError && <div className="docs-empty"><Files size={26} aria-hidden="true" />
              <strong>{filtered ? '未找到匹配的文档' : '暂无文档'}</strong>
              {can('document:upload') && !filtered && <button type="button" className="docs-button docs-button--plain" onClick={() => setUploadOpen(true)}>上传第一份文档</button>}
            </div>}
        </div>
        {documents && !listError && <PageControls {...documents} loading={loading} onPage={setPage}
          onSize={value => { setSize(value); setPage(1) }} />}
      </div>

      {can('document:download') && preview && <DocumentPreview token={token} documentId={preview.id} knowledgeBaseId={knowledgeBaseId} version={preview.indexedVersion} onClose={()=>setPreview(undefined)}/>}
      {selectedDocumentId && <DocumentDetails library={library} key={`${selectedDocumentId}:${initialChunkIndex ?? ''}`} token={token}
        knowledgeBaseId={knowledgeBaseId} documentId={selectedDocumentId} initialChunkIndex={initialChunkIndex}
        refreshKey={refreshKey} onClose={() => onSelectDocument(null)} onUnlink={setUnlinkTarget}
        onIndexQueued={() => setRevision(value => value + 1)} />}

      {can('document:upload') && linkOpen && <LinkFilesDialog token={token} knowledgeBaseId={knowledgeBaseId} onClose={() => setLinkOpen(false)} onComplete={linkedFiles} />}
      {can('document:delete') && unlinkTarget && <UnlinkDialog token={token} knowledgeBaseId={knowledgeBaseId} document={unlinkTarget}
        onClose={() => setUnlinkTarget(null)} onUnlinked={() => unlinked(unlinkTarget)} />}
    </div>
  )
}

function LinkFilesDialog({ token, knowledgeBaseId, onClose, onComplete }: {
  token: string; knowledgeBaseId: string; onClose: () => void
  onComplete: (linked: number, existing: number, failed: number) => void
}) {
  const [selectedIds, setSelectedIds] = useState<string[]>([])
  const [progress, setProgress] = useState<{ completed: number; total: number } | null>(null)
  const [pickerRevision, setPickerRevision] = useState(0)
  const [summary, setSummary] = useState('')
  const [errors, setErrors] = useState<string[]>([])
  const mounted = useRef(false)

  useEffect(() => {
    mounted.current = true
    return () => { mounted.current = false }
  }, [])

  async function linkFiles(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (progress || selectedIds.length === 0) return

    setSummary('')
    setErrors([])
    setProgress({ completed: 0, total: selectedIds.length })
    let linked = 0
    let existing = 0
    const failed: string[] = []
    const failureReasons = new Set<string>()

    for (const [index, fileId] of selectedIds.entries()) {
      try {
        await api.linkDocument(token, knowledgeBaseId, fileId)
        linked += 1
      } catch (cause) {
        if (cause instanceof ApiError && cause.code === FILE_ALREADY_LINKED) {
          existing += 1
        } else {
          failed.push(fileId)
          failureReasons.add(errorMessage(cause))
        }
      }
      if (!mounted.current) return
      setProgress({ completed: index + 1, total: selectedIds.length })
    }

    setProgress(null)
    setSelectedIds(failed)
    if (failed.length > 0) {
      setSummary(linkSummary(linked, existing))
      setErrors([...failureReasons])
      if (linked + existing > 0) setPickerRevision(value => value + 1)
    }
    onComplete(linked, existing, failed.length)
  }

  return (
    <Modal title="引用已有文件" wide onClose={() => { if (!progress) onClose() }}>
      <h2>引用已有文件</h2>
      <p className="modal-lead">选择账号中已有的文件。添加后，本知识库会为它们建立索引。</p>
      <form className="docs-link-form" onSubmit={linkFiles}>
        <FilePicker token={token} knowledgeBaseId={knowledgeBaseId} selectedIds={selectedIds} disabled={progress !== null}
          refreshKey={pickerRevision} onChange={setSelectedIds} />
        {summary && <p className="docs-message docs-message--success" role="status"><CircleCheck size={16} aria-hidden="true" />{summary}</p>}
        {errors.length > 0 && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />
          <div><strong>未成功引用的文件仍保留选中，可以重试。</strong><ul>{errors.map(message => <li key={message}>{message}</li>)}</ul></div>
        </div>}
        <div className="modal-actions">
          <button type="button" className="button secondary" disabled={progress !== null} onClick={onClose}>取消</button>
          <button type="submit" className="button primary" disabled={progress !== null || selectedIds.length === 0}>
            {progress ? <><LoaderCircle size={16} className="docs-spin" aria-hidden="true" />正在引用 {progress.completed} / {progress.total}</> : '确认引用'}
          </button>
        </div>
      </form>
    </Modal>
  )
}

function UploadForm({ token, knowledgeBaseId, queue, onClose, onUploaded }: {
  token: string; knowledgeBaseId: string; queue: ReturnType<typeof useFileUploadQueue>;
  onClose: () => void; onUploaded: (documents: KnowledgeDocumentResponse[]) => void
}) {
  const [reuse,setReuse]=useState(true)
  const [chunkSize, setChunkSize] = useState('')
  const [chunkOverlap, setChunkOverlap] = useState('')
  const [error, setError] = useState('')

  async function handleUpload(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (queue.busy || !queue.uploadable) return
    const options: DocumentUploadOptions = {}
    if (chunkSize !== '') options.chunkSizeCharacters = Number(chunkSize)
    if (chunkOverlap !== '') options.chunkOverlapCharacters = Number(chunkOverlap)
    if (options.chunkSizeCharacters !== undefined && options.chunkOverlapCharacters !== undefined &&
      options.chunkOverlapCharacters >= options.chunkSizeCharacters) {
      setError('重叠长度须小于切片长度')
      return
    }
    setError('')
    const batch = await queue.upload(async file => {
      const same=reuse?await findDuplicate(token,file):undefined
      if(same){
        if(same.references.some(ref=>ref.knowledgeBaseId===knowledgeBaseId))throw new Error('此库已有相同内容的文件「'+same.fileName+'」')
        return api.linkDocument(token,knowledgeBaseId,same.id,options)
      }
      return api.uploadDocument(token, knowledgeBaseId, file, options)
    })
    if (!batch) return
    if (batch.remaining === 0) {
      setChunkSize('')
      setChunkOverlap('')
    }
    if (batch.uploaded.length > 0) onUploaded(batch.uploaded)
  }

  return (
    <form className="docs-upload" onSubmit={handleUpload}>
      <FileUploadPicker queue={queue} />
      <label className="ws-check"><input type="checkbox" checked={reuse} disabled={queue.busy} onChange={e=>setReuse(e.target.checked)}/>内容相同时，直接引用已有原文件</label>
      <details className="docs-upload-settings">
        <summary><ChevronDown size={14} aria-hidden="true" />切片设置<span>选填，应用于本批文件</span></summary>
        <div className="docs-settings-grid">
          <label>切片长度（字符）<input type="number" min="1" max="2147483647" step="1" placeholder="沿用知识库设置"
            value={chunkSize} onChange={event => setChunkSize(event.target.value)} disabled={queue.busy} /></label>
          <label>重叠长度（字符）<input type="number" min="0" max="2147483647" step="1" placeholder="沿用知识库设置"
            value={chunkOverlap} onChange={event => setChunkOverlap(event.target.value)} disabled={queue.busy} /></label>
        </div>
      </details>
      {error && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{error}</div>}
      <SplitPreview token={token} libraryId={knowledgeBaseId} files={queue.entries.filter(e=>e.state==='ready').map(e=>e.file)} length={chunkSize} overlap={chunkOverlap}/>
      <div className="docs-actions docs-upload-actions">
        <button type="button" className="docs-button docs-button--outline" disabled={queue.busy} onClick={onClose}>关闭</button>
        <button type="submit" className="docs-button docs-button--primary" disabled={queue.busy || !queue.uploadable}>
          {queue.busy ? <LoaderCircle size={16} className="docs-spin" aria-hidden="true" /> : <UploadCloud size={16} aria-hidden="true" />}
          {queue.busy ? '正在上传' : '开始上传'}
        </button>
      </div>
    </form>
  )
}

function DocumentDetails({ token, library, knowledgeBaseId, documentId, initialChunkIndex, refreshKey, onClose, onUnlink, onIndexQueued }: {
  library: KnowledgeBaseResponse; token: string; knowledgeBaseId: string; documentId: string; initialChunkIndex?: number; refreshKey?: number;
  onClose: () => void; onUnlink: (document: KnowledgeDocumentResponse) => void; onIndexQueued: () => void
}) {
  const [document, setDocument] = useState<KnowledgeDocumentResponse | null>(null)
  const [error, setError] = useState('')
  const can = useCan()
  const [indexError, setIndexError] = useState('')
  const [submittingIndex, setSubmittingIndex] = useState(false)
  const [revision, setRevision] = useState(0)
  const section = useRef<HTMLElement>(null)
  const wasIndexing = useRef(false)

  useEffect(() => {
    if (initialChunkIndex === undefined) scrollToElement(section.current, 'start')
  }, [initialChunkIndex])

  useEffect(() => {
    let active = true
    let timer: number | undefined
    const pollAgain = () => { timer = window.setTimeout(() => setRevision(value => value + 1), POLL_DELAY) }
    api.getDocument(token, knowledgeBaseId, documentId).then(result => {
      if (!active) return
      setError('')
      setDocument(result)
      wasIndexing.current = isIndexing(result.status)
      if (wasIndexing.current) pollAgain()
    }).catch(error => {
      if (!active) return
      setError(errorMessage(error))
      if (wasIndexing.current && error instanceof ApiError && (error.status === 0 || error.status === 429 || error.status >= 500)) {
        pollAgain()
      }
    })
    return () => { active = false; window.clearTimeout(timer) }
  }, [token, knowledgeBaseId, documentId, revision, refreshKey])

  async function submitIndex() {
    if (submittingIndex) return
    setSubmittingIndex(true)
    setIndexError('')
    try {
      const queued = await api.reindexDocument(token, knowledgeBaseId, documentId)
      wasIndexing.current = true
      setDocument(queued)
      setRevision(value => value + 1)
      onIndexQueued()
    } catch (cause) {
      setIndexError(errorMessage(cause))
      if (cause instanceof ApiError && cause.code === INDEX_ALREADY_QUEUED) {
        setRevision(value => value + 1)
        onIndexQueued()
      }
    } finally {
      setSubmittingIndex(false)
    }
  }

  return (
    <section ref={section} className="docs-card docs-detail" aria-label="文档详情">
      <header className="docs-card-head">
        <div className="docs-detail-title"><span className="docs-file-icon"><FileText size={19} aria-hidden="true" /></span>
          <div><h2>{document?.fileName ?? '文档详情'}</h2>{document && <p>{formatBytes(document.sizeBytes)} · 添加于 {formatDate(document.createdAt)}</p>}</div>
        </div>
        <div className="docs-actions">
          {can('kb:rebuild') && document && !error && !isIndexing(document.status) && <button type="button" className="docs-button docs-button--outline"
            disabled={submittingIndex} onClick={() => void submitIndex()}>
            {submittingIndex ? <LoaderCircle size={16} className="docs-spin" aria-hidden="true" /> : <RefreshCw size={16} aria-hidden="true" />}
            {submittingIndex ? '提交中' : document.status === 'FAILED' ? '重试索引' : '重建索引'}
          </button>}
          {can('document:delete') && document && <button type="button" className="docs-icon-button docs-icon-button--delete" aria-label="移除当前文档的引用" title="移除引用"
            onClick={() => onUnlink(document)}><Unlink2 size={16} aria-hidden="true" /></button>}
          <button type="button" className="docs-icon-button" aria-label="关闭文档详情" onClick={onClose}><X size={17} aria-hidden="true" /></button>
        </div>
      </header>
      {error && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{error}
        <button type="button" className="docs-button docs-button--plain" onClick={() => setRevision(value => value + 1)}>重试</button>
      </div>}
      {indexError && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{indexError}
        <button type="button" className="docs-icon-button" aria-label="关闭索引操作提示" onClick={() => setIndexError('')}><X size={15} aria-hidden="true" /></button>
      </div>}
      {!document && !error && <div className="docs-empty" role="status"><LoaderCircle className="docs-spin" size={22} />加载详情中</div>}
      {document && <>
        <MetadataEditor key={documentId} token={token} knowledgeBaseId={knowledgeBaseId} documentId={documentId}/>
        <OnlineText key={document.fileId} token={token} fileId={document.fileId} format={document.format} onSaved={()=>setRevision(value=>value+1)}/>
        <dl className="docs-metadata">
          <div><dt>索引状态</dt><dd aria-live="polite"><StatusLabel indexProgress={document.indexProgress} status={document.status} indexedAt={document.indexedAt} /></dd></div>
          <div><dt>本轮尝试次数</dt><dd>{document.indexAttempts}</dd></div>
          <div><dt>向量模型</dt><dd>{document.embeddingModel ?? '—'}</dd></div>
          <div><dt>切片长度</dt><dd>{document.chunkSizeCharacters ?? '—'}</dd></div>
          <div><dt>重叠长度</dt><dd>{document.chunkOverlapCharacters ?? '—'}</dd></div>
          <div><dt>已发布切片数</dt><dd>{document.chunkCount ?? '—'}</dd></div>
          <div><dt>上次成功索引</dt><dd>{formatDate(document.indexedAt)}</dd></div>
        </dl>
        {document.indexProgress && <DocumentIndexProgress {...document.indexProgress} />}
        {document.indexError && <div className="docs-message docs-message--error"><CircleAlert size={16} aria-hidden="true" />{document.indexError}</div>}
        {!compatible(document,library)?<p className="ws-error">索引模型与当前知识库不匹配，文档将不参与检索。请执行整库重建。</p>:
          document.status !== 'READY' && document.indexedAt && <p className="docs-detail-note">仍可查看和检索上次发布的切片。</p>}
        {can('chunk:read') && document.indexedAt && <DocumentChunks token={token} knowledgeBaseId={knowledgeBaseId} documentId={documentId}
          initialChunkIndex={initialChunkIndex} refreshKey={refreshKey} indexedAt={document.indexedAt} />}
        {isIndexing(document.status) && !document.indexedAt && <p className="docs-detail-note">索引完成后，切片将在此处显示。</p>}
      </>}
    </section>
  )
}

function DocumentChunks({ token, knowledgeBaseId, documentId, initialChunkIndex, refreshKey, indexedAt }: {
  token: string; knowledgeBaseId: string; documentId: string; initialChunkIndex?: number; refreshKey?: number; indexedAt: string
}) {
  const [page, setPage] = useState(initialChunkIndex !== undefined ? Math.floor(initialChunkIndex / PAGE_SIZE) + 1 : 1)
  const [chunks, setChunks] = useState<PageResult<KnowledgeDocumentChunkResponse> | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  const target = useRef<HTMLElement>(null)
  const located = useRef(false)

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    api.listChunks(token, knowledgeBaseId, documentId, { page, size: PAGE_SIZE }).then(result => {
      if (!active) return
      const lastPage = Math.max(1, Math.ceil(result.total / result.size))
      if (result.page > lastPage) {
        setPage(lastPage)
        return
      }
      setChunks(result)
    }).catch(error => {
      if (active) setError(errorMessage(error))
    }).finally(() => {
      if (active) setLoading(false)
    })
    return () => { active = false }
  }, [token, knowledgeBaseId, documentId, page, revision, refreshKey, indexedAt])

  useEffect(() => {
    if (!located.current && target.current) {
      located.current = true
      scrollToElement(target.current, 'center')
    }
  }, [chunks])

  return (
    <div className="docs-chunks" aria-busy={loading}>
      <h3>文档切片</h3>
      {error && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{error}
        <button type="button" className="docs-button docs-button--plain" onClick={() => setRevision(value => value + 1)}>重试</button>
      </div>}
      {loading && !chunks && <p className="docs-detail-note" role="status">加载切片中</p>}
      {chunks?.records.length === 0 && <p className="docs-detail-note">暂无切片</p>}
      {chunks && chunks.records.length > 0 && <>
        <div className="docs-chunk-list">{chunks.records.map(chunk => {
          const selected = chunk.chunkIndex === initialChunkIndex
          const source = formatDocumentSource(chunk)
          return <article key={chunk.id} ref={selected ? target : undefined} className={`docs-chunk${selected ? ' docs-chunk--selected' : ''}`}>
            <h4>切片 {chunk.chunkIndex + 1}{source && <span>{source}</span>}</h4>
            <p>{chunk.content}</p>
          </article>
        })}</div>
        <PageControls {...chunks} loading={loading} onPage={setPage} />
      </>}
    </div>
  )
}

function UnlinkDialog({ token, knowledgeBaseId, document, onClose, onUnlinked }: {
  token: string; knowledgeBaseId: string; document: KnowledgeDocumentResponse; onClose: () => void; onUnlinked: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const title = useId()
  const description = useId()
  const [deleting, setDeleting] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    const current = dialog.current
    current?.showModal()
    return () => current?.close()
  }, [])

  const recycle=useCan()('kb:trash')
  async function removeDocument() {
    if (deleting) return
    setDeleting(true)
    setError('')
    try {
      if(recycle) await request('/workspace/trash',{token,method:'POST',json:{kind:'DOCUMENT',knowledgeBaseId,ids:[document.id]}})
      else await api.deleteDocument(token, knowledgeBaseId, document.id)
      onUnlinked()
    } catch (error) {
      setError(errorMessage(error))
      setDeleting(false)
    }
  }

  return (
    <dialog ref={dialog} className="docs-confirm" aria-labelledby={title} aria-describedby={description} onCancel={event => {
      event.preventDefault()
      if (!deleting) onClose()
    }}>
      <span className="docs-confirm-icon"><Unlink2 size={21} aria-hidden="true" /></span>
      <h2 id={title}>移除引用</h2>
      <p id={description}>「{document.fileName}」的引用及索引切片{recycle?'将移入回收站':'将永久移除'}。原文件仍保存在账号文档库中。</p>
      {error && <div className="docs-message docs-message--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{error}</div>}
      <div className="docs-actions">
        <button type="button" className="docs-button docs-button--outline" autoFocus disabled={deleting} onClick={onClose}>取消</button>
        <button type="button" className="docs-button docs-button--danger" disabled={deleting} onClick={removeDocument}>
          {deleting ? '正在移除' : '确认移除'}
        </button>
      </div>
    </dialog>
  )
}
