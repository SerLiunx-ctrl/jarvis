import { useEffect, useRef, useState } from 'react'
import { CircleAlert, CircleCheck, FileText, LoaderCircle, UploadCloud, X } from 'lucide-react'
import { DOCUMENT_FILE_ACCEPT, isSupportedDocumentFile } from '../api'
import './FileUploadQueue.css'
import { startUpload } from './uploadActivity'
import { quotaValue, useAccount } from '../access'

type QueueEntry = {
  id: number
  file: File
  state: 'ready' | 'uploading' | 'uploaded' | 'failed' | 'invalid'
  error?: string
}

export type UploadBatchResult<T> = { uploaded: T[]; remaining: number }

export function useFileUploadQueue() {
  const [entries, setEntries] = useState<QueueEntry[]>([])
  const [progress, setProgress] = useState<{ completed: number; total: number } | null>(null)
  const [summary, setSummary] = useState('')
  const nextId = useRef(0)
  const running = useRef(false)
  const mounted = useRef(false)

  useEffect(() => {
    mounted.current = true
    return () => { mounted.current = false }
  }, [])

  function addFiles(files: FileList) {
    if (running.current || files.length === 0) return
    const added = Array.from(files, (file): QueueEntry => {
      const id = nextId.current++
      if (file.size === 0) return { id, file, state: 'invalid', error: '文件内容不能为空' }
      if (!isSupportedDocumentFile(file.name)) return { id, file, state: 'invalid', error: '文件格式不支持' }
      return { id, file, state: 'ready' }
    })
    setSummary('')
    setEntries(previous => [...previous, ...added])
  }

  function removeFile(id: number) {
    if (!running.current) setEntries(previous => previous.filter(entry => entry.id !== id))
  }

  function clear() {
    if (running.current) return
    setEntries([])
    setSummary('')
  }

  async function upload<T>(send: (file: File) => Promise<T>): Promise<UploadBatchResult<T> | undefined> {
    const batch = entries.filter(entry => entry.state === 'ready' || entry.state === 'failed')
    if (running.current || batch.length === 0) return

    running.current = true
    setSummary('')
    setProgress({ completed: 0, total: batch.length })
    setEntries(previous => previous.map(entry => entry.state === 'failed'
      ? { ...entry, state: 'ready', error: undefined } : entry))
    const uploaded: T[] = []
    try {
      for (const [index, entry] of batch.entries()) {
        const report = startUpload(entry.file.name, batch.length)
        updateEntry(entry.id, 'uploading')
        try {
          uploaded.push(await send(entry.file))
          report('已上传',index+1)
          if (!mounted.current) return
          updateEntry(entry.id, 'uploaded')
        } catch (cause) {
          report('上传失败',index+1)
          if (!mounted.current) return
          updateEntry(entry.id, 'failed', cause instanceof Error ? cause.message : '上传失败，请重试')
        }
        setProgress({ completed: index + 1, total: batch.length })
      }
      const failed = batch.length - uploaded.length
      const remaining = entries.length - uploaded.length
      setEntries(previous => previous.filter(entry => entry.state !== 'uploaded'))
      if (remaining > 0) setSummary(failed > 0 ? `已上传 ${uploaded.length} 个，${failed} 个失败` : `已上传 ${uploaded.length} 个`)
      return { uploaded, remaining }
    } finally {
      running.current = false
      if (mounted.current) setProgress(null)
    }
  }

  function updateEntry(id: number, state: QueueEntry['state'], error?: string) {
    setEntries(previous => previous.map(entry => entry.id === id ? { ...entry, state, error } : entry))
  }

  return {
    entries, progress, summary, addFiles, removeFile, clear, upload,
    uploadable: entries.some(entry => entry.state === 'ready' || entry.state === 'failed'),
    busy: progress !== null,
  }
}

const statusLabels: Record<QueueEntry['state'], string> = {
  ready: '待上传', uploading: '上传中', uploaded: '已上传', failed: '上传失败', invalid: '无法上传',
}

const fileSize = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 1 })

function formatFileSize(bytes: number) {
  if (bytes >= 1024 * 1024) return `${fileSize.format(bytes / (1024 * 1024))} MB`
  if (bytes >= 1024) return `${fileSize.format(bytes / 1024)} KB`
  return `${bytes} B`
}

export function FileUploadPicker({ queue }: { queue: ReturnType<typeof useFileUploadQueue> }) {
  const input = useRef<HTMLInputElement>(null)
  const [dragging, setDragging] = useState(false)
  const { limits, usage, permissions } = useAccount()
  const remaining = limits.storageBytes === -1 ? -1
    : Math.max(0, limits.storageBytes - usage.storageBytes - (usage.reservedStorageBytes ?? 0))

  return <div className="file-upload-picker">
    <div className={`file-upload-dropzone${dragging ? ' file-upload-dropzone--active' : ''}`}
      onDragOver={event => {
        event.preventDefault()
        event.dataTransfer.dropEffect = queue.busy ? 'none' : 'copy'
        if (!queue.busy) setDragging(true)
      }} onDragLeave={event => {
        if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) setDragging(false)
      }} onDrop={event => {
        event.preventDefault()
        setDragging(false)
        queue.addFiles(event.dataTransfer.files)
      }}>
      <input ref={input} type="file" aria-label="选择文档文件，可多选" accept={DOCUMENT_FILE_ACCEPT} hidden multiple
        disabled={queue.busy} onChange={event => {
          if (event.currentTarget.files) queue.addFiles(event.currentTarget.files)
          event.currentTarget.value = ''
        }} />
      <span className="file-upload-icon"><UploadCloud size={20} aria-hidden="true" /></span>
      <div className="file-upload-instructions">
        <strong>{queue.entries.length ? `已选择 ${queue.entries.length} 个文件` : '将文件拖到此处'}</strong>
        <span>可多选，支持 TXT、Markdown、Word、Excel、PPT、CSV、JSON、XML、HTML、PDF、PNG 和 JPEG</span>
        <span>单文件上限 {quotaValue('fileBytes', limits.fileBytes)} · 剩余空间 {quotaValue('storageBytes', remaining)}</span>
        {(!permissions.includes('document:ocr') || limits.dailyOcrPages === 0) &&
          <span>文字识别未开放，图片和扫描件无法生成文字索引。</span>}
      </div>
      <button type="button" className="button secondary" disabled={queue.busy} onClick={() => input.current?.click()}>
        {queue.entries.length ? '继续添加' : '选择文件'}
      </button>
    </div>
    {queue.entries.length > 0 && <ul className="file-upload-list" aria-label="上传队列">
      {queue.entries.map(({ id, file, state, error }) => <li key={id} className="file-upload-row">
        <FileText className="file-upload-row-icon" size={16} aria-hidden="true" />
        <div className="file-upload-file">
          <strong title={file.name}>{file.name}</strong>
          <small>{formatFileSize(file.size)}</small>
          {error && <small className="file-upload-row-error">{error}</small>}
        </div>
        <span className={`file-upload-status file-upload-status--${state}`}>
          {state === 'uploading' && <LoaderCircle className="spin" size={13} aria-hidden="true" />}
          {state === 'uploaded' && <CircleCheck size={13} aria-hidden="true" />}
          {error && <CircleAlert size={13} aria-hidden="true" />}
          {statusLabels[state]}
        </span>
        {!queue.busy && <button type="button" className="icon-button" aria-label={`从队列移除 ${file.name}`} title="从队列移除"
          onClick={() => queue.removeFile(id)}><X size={15} aria-hidden="true" /></button>}
      </li>)}
    </ul>}
    {queue.progress && <div className="file-upload-progress">
      <span role="status">已处理 {queue.progress.completed} / {queue.progress.total} 个文件</span>
      <progress aria-label="文件上传进度" max={queue.progress.total} value={queue.progress.completed} />
    </div>}
    {queue.summary && <p className="file-upload-summary" role="status">{queue.summary}</p>}
  </div>
}
