import { TableHead, TableRow, TableSettings, useDocumentTable } from './DocumentTable'
import { useCan } from '../access'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import {
  ArrowUpRight, ChevronLeft, ChevronRight, CircleAlert, Download, FileText, Files, Link2, LoaderCircle, Pencil,
  RefreshCw, Search, Trash2, Upload,
} from 'lucide-react'
import { api, request, ApiError, DOCUMENT_FORMAT_LABELS } from '../api'
import type { AccountFileResponse, DocumentFormat, DocumentStatus, PageResult } from '../api'
import { Modal } from './Dialogs'
import { FileUploadPicker, useFileUploadQueue, type UploadBatchResult } from './FileUploadQueue'
import './DocumentLibraryPanel.css'
import { Eye, History } from 'lucide-react'
import { DocumentPreview } from './DocumentPreview'
import { FileTools, findDuplicate } from './FileTools'

export interface DocumentLibraryPanelProps {
  token: string
  notify: (message: string) => void
  onOpenKnowledgeBase: (knowledgeBaseId: string, documentId?: string) => void
  uploadRequest?: number
  onUploadRequestHandled?: () => void
  onDocumentsChange?: () => void
}

type DocumentDialog = { type: 'upload' }
  | { type: 'details' | 'rename' | 'delete'; file: AccountFileResponse }
type ReferenceFilter = '' | 'referenced' | 'unreferenced'

const PAGE_SIZE = 20
const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })
const statusLabels: Record<DocumentStatus, string> = { PENDING: '待索引', PROCESSING: '索引中', READY: '已就绪', FAILED: '索引失败' }

function fileSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function errorMessage(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback
}

function ErrorNotice({ message }: { message: string }) {
  return <p className="file-library-error" role="alert"><CircleAlert size={16} aria-hidden="true" />{message}</p>
}

export function DocumentLibraryPanel({ token, notify, onOpenKnowledgeBase, uploadRequest, onUploadRequestHandled,
  onDocumentsChange }: DocumentLibraryPanelProps) {
  const [searchInput, setSearchInput] = useState('')
  const [name, setName] = useState('')
  const [filters,setFilters]=useState({folder:'',tag:''})
  const [applied,setApplied]=useState(filters)
  const can = useCan()
  const [preview,setPreview]=useState<string>()
  const [tools,setTools]=useState<AccountFileResponse>()
  const [format, setFormat] = useState<DocumentFormat | ''>('')
  const [reference, setReference] = useState<ReferenceFilter>('')
  const [page, setPage] = useState(1)
  const layout = useDocumentTable('files', token, can('kb:workspace'), () => setPage(1))
  const { ready, sortBy, sortOrder } = layout
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<PageResult<AccountFileResponse> | null>(null)
  const [loading, setLoading] = useState(true)
  const [listError, setListError] = useState('')
  const [downloadError, setDownloadError] = useState('')
  const [downloading, setDownloading] = useState<string | null>(null)
  const [dialog, setDialog] = useState<DocumentDialog | null>(null)
  const [selected, setSelected] = useState<string[]>([])
  const [removing, setRemoving] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [batchError, setBatchError] = useState('')
  const available = result?.records.filter(file => !file.referenceCount).map(file => file.id) ?? []

  async function deleteSelected() {
    if (deleting || !selected.length) return
    setDeleting(true)
    setBatchError('')
    try {
      if(can('kb:trash')) await request('/workspace/trash',{token,method:'POST',json:{kind:'FILE',ids:selected}})
      else await request('/files/batch', { method: 'DELETE', token, query: { fileIds: selected.join(',') } })
      notify(`已删除 ${selected.length} 份原文件`)
      setRemoving(false)
      reload()
      onDocumentsChange?.()
    } catch (error) {
      setBatchError(errorMessage(error, '批量删除失败'))
    } finally {
      setDeleting(false)
    }
  }
  const lastUploadRequest = useRef(0)

  useEffect(() => {
    if (!uploadRequest) {
      lastUploadRequest.current = 0
      return
    }
    if (uploadRequest === lastUploadRequest.current) return
    lastUploadRequest.current = uploadRequest
    setDialog({ type: 'upload' })
    onUploadRequestHandled?.()
  }, [uploadRequest, onUploadRequestHandled])

  useEffect(() => {
    let active = true
    setLoading(true)
    setSelected([])
    setListError('')
    if (!ready) return
    void api.listFiles(token, {
      sortBy, sortOrder,
      page, size: PAGE_SIZE, name: name || undefined, format: format || undefined,
      folder:applied.folder.trim()||undefined,tag:applied.tag.trim()||undefined,
      referenced: reference === '' ? undefined : reference === 'referenced',
    }).then(next => {
      if (!active) return
      const lastPage = Math.max(1, Math.ceil(next.total / next.size))
      if (next.page > lastPage) {
        setPage(lastPage)
        return
      }
      setResult(next)
      setLoading(false)
    }).catch(error => {
      if (!active) return
      setListError(errorMessage(error, '无法加载文档，请重试。'))
      setLoading(false)
    })
    return () => { active = false }
  }, [token, page, name, format, reference, revision, applied, ready, sortBy, sortOrder])

  const filtered = Boolean(name || format || reference || applied.folder || applied.tag)
  const lastPage = result ? Math.max(1, Math.ceil(result.total / result.size)) : 1
  const reload = () => setRevision(value => value + 1)
  const closeDialog = () => setDialog(null)

  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setPage(1)
    setName(searchInput.trim())
    setApplied(filters)
  }

  function resetFilters() {
    setFilters({folder:'',tag:''});setApplied({folder:'',tag:''})
    setSearchInput('')
    setName('')
    setFormat('')
    setReference('')
    setPage(1)
  }

  function showDetails(file: AccountFileResponse) {
    setDownloadError('')
    setDialog({ type: 'details', file })
  }

  function saved(message: string, file?: AccountFileResponse) {
    if (file) {
      setPage(1)
      showDetails(file)
    } else {
      closeDialog()
    }
    reload()
    onDocumentsChange?.()
    notify(message)
  }

  function uploaded(batch: UploadBatchResult<AccountFileResponse>) {
    const count = batch.uploaded.length
    if (count === 0) return
    setPage(1)
    const message = count === 1 ? '文档已上传' : `已上传 ${count} 份文档`
    if (batch.remaining === 0) {
      saved(message, count === 1 ? batch.uploaded[0] : undefined)
      return
    }
    reload()
    onDocumentsChange?.()
    notify(message)
  }

  async function download(file: AccountFileResponse) {
    if (downloading) return
    setDownloading(file.id)
    setDownloadError('')
    try {
      const blob = await api.downloadFile(token, file.id)
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = file.fileName
      document.body.append(link)
      link.click()
      link.remove()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (error) {
      setDownloadError(errorMessage(error, '无法下载原文件，请重试。'))
    } finally {
      setDownloading(null)
    }
  }

  return <section className="file-library" aria-labelledby="file-library-title">
    <header className="file-library-header">
      <div><h1 id="file-library-title">所有文档</h1><p>管理账号下的原文件，并查看引用这些文件的知识库。</p></div>
      <div className="file-library-buttons">
        <TableSettings layout={layout}/>
        <button type="button" className="button secondary" aria-label="刷新文档列表" title="刷新" disabled={loading} onClick={reload}>
          <RefreshCw size={16} aria-hidden="true" />
        </button>
        {can('document:upload') && <button type="button" className="button primary" onClick={() => setDialog({ type: 'upload' })}>
          <Upload size={16} aria-hidden="true" />上传文档
        </button>}
      </div>
    </header>

    <div className="file-library-card">
      <div className="file-library-toolbar">
        <form className="file-library-search" role="search" aria-label="文档搜索" onSubmit={search}>
          <div className="file-library-search-input"><Search size={16} aria-hidden="true" />
            <input type="search" aria-label="搜索文件名" placeholder="搜索文件名" value={searchInput}
              onChange={event => setSearchInput(event.target.value)} />
          </div>
          <input className="ws-filter" type="search" aria-label="文件夹路径" placeholder="文件夹路径" value={filters.folder} onChange={e=>setFilters({...filters,folder:e.target.value})}/>
          <input className="ws-filter" type="search" aria-label="文件标签" placeholder="标签" value={filters.tag} onChange={e=>setFilters({...filters,tag:e.target.value})}/>
          <button className="button secondary" type="submit">搜索</button>
        </form>
        <div className="file-library-filters">
          <select aria-label="文档格式" value={format} onChange={event => { setFormat(event.target.value as DocumentFormat | ''); setPage(1) }}>
            <option value="">全部格式</option>
            {Object.entries(DOCUMENT_FORMAT_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
          <select aria-label="引用状态" value={reference} onChange={event => { setReference(event.target.value as ReferenceFilter); setPage(1) }}>
            <option value="">全部引用状态</option><option value="referenced">已引用</option><option value="unreferenced">未引用</option>
          </select>
          {filtered && <button className="text-button" type="button" onClick={resetFilters}>清空筛选</button>}
        </div>
      </div>
      {downloadError && dialog?.type !== 'details' && <ErrorNotice message={downloadError} />}
      {can('document:delete') && selected.length > 0 && <div className="ws-batch ws-row">
        <strong>已选 {selected.length} 份未引用文件</strong>
        <button type="button" className="text-button ws-error" onClick={() => { setBatchError(''); setRemoving(true) }}>批量删除</button>
        <button type="button" className="text-button" onClick={() => setSelected([])}>取消选择</button>
      </div>}
      {can('document:delete') && removing && <Modal title="批量删除原文件" onClose={() => { if (!deleting) setRemoving(false) }}>
        <h2>删除 {selected.length} 份原文件？</h2>
        <p className="modal-lead">原文件及其历史版本{can('kb:trash')?'将移入回收站':'将被永久删除'}。如果其中有文件刚被引用，整批将保留。</p>
        {batchError && <ErrorNotice message={batchError}/>}
        <div className="modal-actions">
          <button className="button secondary" disabled={deleting} onClick={() => setRemoving(false)}>取消</button>
          <button className="button destructive" disabled={deleting} onClick={() => void deleteSelected()}>确认删除</button>
        </div>
      </Modal>}
      <div aria-busy={loading}>
        {loading ? <div className="file-library-empty" role="status"><LoaderCircle className="spin" size={21} aria-hidden="true" />正在加载文档</div>
          : listError ? <div className="file-library-empty"><ErrorNotice message={listError} />
            <button className="button secondary" type="button" onClick={reload}>重试</button></div>
          : result?.records.length ? <div className="file-library-table-wrap"><table className="file-library-table dt-table" style={{ minWidth: layout.width }}>
            <caption className="sr-only">账号文档列表</caption>
            <TableHead layout={layout}><input type="checkbox" aria-label="全选本页未引用文件"
              disabled={!can('document:delete') || !available.length} checked={available.length > 0 && selected.length === available.length}
              onChange={e => setSelected(e.target.checked ? available : [])}/></TableHead>
            <tbody>{result.records.map(file => <TableRow layout={layout} key={file.id}>
              <td className="file-pick"><input type="checkbox" aria-label={'选择 '+file.fileName} checked={selected.includes(file.id)}
                disabled={!can('document:delete') || !!file.referenceCount} title={file.referenceCount ? '请先移除知识库引用' : '选择原文件'}
                onChange={e => setSelected(e.target.checked ? [...selected, file.id] : selected.filter(id => id !== file.id))}/></td>
              <td><button className="file-library-name" type="button" title={file.fileName} onClick={() => showDetails(file)}>
                <span className="file-library-icon"><FileText size={17} aria-hidden="true" /></span><span>{file.fileName}</span></button>
                <div className="ws-file-meta">{file.folder&&<button onClick={()=>{const f={...applied,folder:file.folder};setFilters(f);setApplied(f);setPage(1)}}>{file.folder}</button>}
                  {file.tags.map(tag=><button key={tag} onClick={()=>{const f={...applied,tag};setFilters(f);setApplied(f);setPage(1)}}>#{tag}</button>)}
                  {file.currentVersion>1&&<span>v{file.currentVersion}</span>}</div></td>
              <td className="file-library-optional">{DOCUMENT_FORMAT_LABELS[file.format]}</td>
              <td className="file-library-optional">{fileSize(file.sizeBytes)}</td>
              <td>{file.referenceCount > 0 ? <button className="text-button file-library-ref" type="button" aria-label={`查看 ${file.fileName} 的引用知识库`}
                onClick={() => showDetails(file)}>
                <Link2 size={15} aria-hidden="true" />
                <span>{file.references.slice(0, 2).map(reference => reference.name).join('、')}</span>
                <small>{file.referenceCount} 个</small>
              </button> : <span>未引用</span>}</td>
              <td className="file-library-optional"><time dateTime={file.createdAt}>{dateFormat.format(new Date(file.createdAt))}</time></td>
              <td><div className="file-library-buttons">
                {can('document:download') && <button className="icon-button" type="button" title="预览原文" aria-label={'预览 '+file.fileName} onClick={()=>setPreview(file.id)}><Eye size={16}/></button>}
                {can('document:update') && <button className="icon-button" type="button" title="文件归类与版本" aria-label={'归类与版本 '+file.fileName} onClick={()=>setTools(file)}><History size={16}/></button>}
                {can('document:download') && <button className="icon-button" type="button" title="下载原文件" aria-label={`下载 ${file.fileName}`}
                  disabled={downloading !== null} onClick={() => void download(file)}>
                  {downloading === file.id ? <LoaderCircle size={16} className="spin" aria-hidden="true" /> : <Download size={16} aria-hidden="true" />}
                </button>}
                {can('document:update') && <button className="icon-button" type="button" title="重命名" aria-label={`重命名 ${file.fileName}`}
                  onClick={() => setDialog({ type: 'rename', file })}><Pencil size={15} aria-hidden="true" /></button>}
                {can('document:delete') && <button className="icon-button file-library-danger" type="button" aria-label={`删除 ${file.fileName}`}
                  aria-description={file.referenceCount > 0 ? '存在知识库引用，无法删除。' : undefined}
                  title={file.referenceCount ? '先从知识库移除该文档的引用' : '删除文档'} disabled={file.referenceCount > 0}
                  onClick={() => setDialog({ type: 'delete', file })}><Trash2 size={16} aria-hidden="true" /></button>}
              </div></td>
            </TableRow>)}</tbody>
          </table></div>
          : <div className="file-library-empty"><Files size={25} aria-hidden="true" />
            <strong>{filtered ? '没有符合筛选条件的文档' : '还没有文档'}</strong>
            {!filtered && can('document:upload') && <button className="text-button" type="button" onClick={() => setDialog({ type: 'upload' })}>上传第一份文档</button>}
          </div>}
      </div>
      {!loading && !listError && result && result.total > 0 && <nav className="file-library-pagination" aria-label="文档列表分页">
        <span>共 {result.total} 份文档</span><div className="file-library-buttons">
          <button className="icon-button" type="button" aria-label="上一页" disabled={result.page <= 1}
            onClick={() => setPage(result.page - 1)}><ChevronLeft size={17} aria-hidden="true" /></button>
          <span aria-current="page">{result.page} / {lastPage}</span>
          <button className="icon-button" type="button" aria-label="下一页" disabled={result.page >= lastPage}
            onClick={() => setPage(result.page + 1)}><ChevronRight size={17} aria-hidden="true" /></button>
        </div>
      </nav>}
    </div>

    {can('document:download') && preview && <DocumentPreview token={token} fileId={preview} onClose={()=>setPreview(undefined)}/>}
    {can('document:update') && tools && <FileTools token={token} file={tools} onClose={()=>setTools(undefined)} onChanged={()=>{reload();onDocumentsChange?.()}}/>}
    {can('document:upload') && dialog?.type === 'upload' && <UploadDialog token={token} onClose={closeDialog} onUploaded={uploaded} />}
    {can('document:update') && dialog?.type === 'rename' && <FileMutationDialog token={token} action="rename" file={dialog.file} onClose={closeDialog}
      onSaved={() => saved('文档已重命名')} />}
    {can('document:delete') && dialog?.type === 'delete' && <FileMutationDialog token={token} action="delete" file={dialog.file} onClose={closeDialog}
      onSaved={() => saved('文档已删除')} onConflict={reload} />}
    {dialog?.type === 'details' && <FileDetails key={dialog.file.id} token={token} fileId={dialog.file.id} onClose={closeDialog}
      downloading={downloading !== null} downloadError={downloadError} onDownload={download}
      onOpenKnowledgeBase={(knowledgeBaseId, documentId) => { closeDialog(); onOpenKnowledgeBase(knowledgeBaseId, documentId) }} />}
  </section>
}

function UploadDialog({ token, onClose, onUploaded }: {
  token: string; onClose: () => void; onUploaded: (batch: UploadBatchResult<AccountFileResponse>) => void
}) {
  const queue = useFileUploadQueue()
  const [detect,setDetect]=useState(true)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const batch = await queue.upload(async file => {
      const same=detect?await findDuplicate(token,file):undefined
      if(same) throw new Error('已有相同内容的文件「'+same.fileName+'」，可直接引用或取消重复检查。')
      return api.uploadFile(token,file)
    })
    if (batch) onUploaded(batch)
  }

  return <Modal title="上传文档" onClose={() => { if (!queue.busy) onClose() }}>
    <h2>上传文档</h2>
    <form className="file-library-form" onSubmit={submit}>
      <FileUploadPicker queue={queue} />
      <label className="ws-check"><input type="checkbox" checked={detect} disabled={queue.busy} onChange={e=>setDetect(e.target.checked)}/>按内容检查重复文件</label>
      <div className="modal-actions">
        <button className="button secondary" type="button" disabled={queue.busy} onClick={onClose}>关闭</button>
        <button className="button primary" type="submit" disabled={queue.busy || !queue.uploadable}>
          {queue.busy && <LoaderCircle size={16} className="spin" aria-hidden="true" />}{queue.busy ? '正在上传' : '开始上传'}
        </button>
      </div>
    </form>
  </Modal>
}

function FileMutationDialog({ token, file, action, onClose, onSaved, onConflict }: {
  token: string; file: AccountFileResponse; action: 'rename' | 'delete'; onClose: () => void; onSaved: () => void;
  onConflict?: () => void
}) {
  const [name, setName] = useState(file.fileName)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const recycle=useCan()('kb:trash')
  const renaming = action === 'rename'
  const title = renaming ? '重命名文档' : '删除文档'

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const fileName = name.trim()
    if (renaming && (!fileName || fileName === '.' || fileName === '..' || fileName.includes('/') || fileName.includes('\\'))) {
      setError('请输入有效的文件名。')
      return
    }
    setBusy(true)
    setError('')
    try {
      if (renaming) await api.renameFile(token, { fileId: file.id, fileName })
      else if(recycle) await request('/workspace/trash',{token,method:'POST',json:{kind:'FILE',ids:[file.id]}})
      else await api.deleteFile(token, file.id)
      onSaved()
    } catch (error) {
      if (error instanceof ApiError && error.status === 409) onConflict?.()
      setError(errorMessage(error, `${title}失败，请重试。`))
      setBusy(false)
    }
  }

  return <Modal title={title} onClose={() => { if (!busy) onClose() }}>
    <h2>{title}</h2>
    <form className="file-library-form modal-form" onSubmit={submit}>
      {renaming ? <label>文件名<input autoFocus required value={name} onChange={event => setName(event.target.value)} disabled={busy} /></label>
        : <p className="file-library-dialog-note">{recycle?'移入回收站':'永久删除'}「{file.fileName}」及其历史版本。</p>}
      {error && <ErrorNotice message={error} />}
      <div className="modal-actions">
        <button type="button" className="button secondary" autoFocus={!renaming} disabled={busy} onClick={onClose}>取消</button>
        <button type="submit" className={'button ' + (renaming ? 'primary' : 'destructive')} disabled={busy || (renaming && name.trim() === file.fileName)}>
          {busy ? '正在提交' : renaming ? '保存名称' : '确认删除'}
        </button>
      </div>
    </form>
  </Modal>
}

function FileDetails({ token, fileId, downloading, downloadError, onClose, onDownload, onOpenKnowledgeBase }: {
  token: string; fileId: string; downloading: boolean; downloadError: string; onClose: () => void;
  onDownload: (file: AccountFileResponse) => Promise<void>;
  onOpenKnowledgeBase: (knowledgeBaseId: string, documentId?: string) => void
}) {
  const can = useCan()
  const [file, setFile] = useState<AccountFileResponse | null>(null)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    let active = true
    setError('')
    void api.getFile(token, fileId).then(document => {
      if (active) setFile(document)
    }).catch(reason => {
      if (active) setError(errorMessage(reason, '无法加载文档详情，请重试。'))
    })
    return () => { active = false }
  }, [token, fileId, revision])

  return <Modal title="文档详情" wide onClose={onClose}>
    <h2>文档详情</h2>
    {error ? <div className="file-library-form"><ErrorNotice message={error} />
      <div><button className="button secondary" type="button" onClick={() => setRevision(value => value + 1)}>重试</button></div></div>
      : file ? <div className="file-library-details">
        <div className="file-library-detail-name"><span className="file-library-icon"><FileText size={18} aria-hidden="true" /></span>
          <strong>{file.fileName}</strong></div>
        <dl className="file-library-meta">
          <div><dt>文件格式</dt><dd>{DOCUMENT_FORMAT_LABELS[file.format]}</dd></div><div><dt>文件大小</dt><dd>{fileSize(file.sizeBytes)}</dd></div>
          <div><dt>上传时间</dt><dd><time dateTime={file.createdAt}>{dateFormat.format(new Date(file.createdAt))}</time></dd></div>
          {file.updatedAt && <div><dt>更新时间</dt><dd><time dateTime={file.updatedAt}>{dateFormat.format(new Date(file.updatedAt))}</time></dd></div>}
        </dl>
        <section className="file-library-reference-list" aria-label="引用知识库">
          <h3>引用知识库 <span>{file.referenceCount} 个</span></h3>
          {file.references.length > 0 ? <ul>{file.references.map(reference => <li key={reference.knowledgeBaseId}>
            <button type="button" disabled={!can('kb:list')} className="file-library-reference-link" onClick={() => onOpenKnowledgeBase(reference.knowledgeBaseId, reference.documentId)}>
              <Link2 size={16} aria-hidden="true" /><strong>{reference.name}</strong>
              <span className={'file-library-index-state file-library-index-state--' + reference.status.toLowerCase()}>{statusLabels[reference.status]}</span>
              <ArrowUpRight size={15} aria-hidden="true" />
            </button>
          </li>)}</ul> : <p>暂无知识库引用该文档。</p>}
          {file.referenceCount > 0 && <p>移除所有知识库引用后，才可以删除原文件。</p>}
        </section>
        {downloadError && <ErrorNotice message={downloadError} />}
        <div className="modal-actions">
          {can('document:download') && <button type="button" className="button secondary" disabled={downloading} onClick={() => void onDownload(file)}>
            {downloading ? <LoaderCircle size={16} className="spin" aria-hidden="true" /> : <Download size={16} aria-hidden="true" />}
            {downloading ? '正在下载' : '下载原文件'}
          </button>}
        </div>
      </div> : <div className="file-library-empty" role="status"><LoaderCircle size={21} className="spin" aria-hidden="true" />正在加载详情</div>}
  </Modal>
}
