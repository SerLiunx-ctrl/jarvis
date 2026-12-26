import { useEffect, useId, useState } from 'react'
import { ChevronLeft, ChevronRight, CircleAlert, FileText, Files, LoaderCircle, Search, X } from 'lucide-react'
import { api, ApiError, type AccountFileResponse, type PageResult } from '../api'
import './FilePicker.css'

interface FilePickerProps {
  token: string
  selectedIds: string[]
  onChange: (ids: string[]) => void
  disabled?: boolean
  knowledgeBaseId?: string
  refreshKey?: number
}

const FILE_PAGE_SIZE = 8

function fileSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export function FilePicker({ token, selectedIds, onChange, disabled = false, knowledgeBaseId, refreshKey }: FilePickerProps) {
  const searchId = useId()
  const resultsId = useId()
  const [draftName, setDraftName] = useState('')
  const [query, setQuery] = useState({ name: '', page: 1 })
  const [result, setResult] = useState<PageResult<AccountFileResponse> | null>(null)
  const [knownNames, setKnownNames] = useState<Map<string, string>>(() => new Map())
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  const selected = new Set(selectedIds)
  const searchPending = draftName.trim() !== query.name

  useEffect(() => {
    const name = draftName.trim()
    if (name === query.name || disabled) return
    const timer = window.setTimeout(() => setQuery({ name, page: 1 }), 240)
    return () => window.clearTimeout(timer)
  }, [disabled, draftName, query.name])

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    void api.listFiles(token, { page: query.page, size: FILE_PAGE_SIZE, name: query.name || undefined }).then(next => {
      if (!active) return
      const lastPage = Math.max(1, Math.ceil(next.total / next.size))
      if (next.page > lastPage) {
        setQuery(current => ({ ...current, page: lastPage }))
        return
      }
      setKnownNames(current => {
        const names = new Map(current)
        for (const file of next.records) names.set(file.id, file.fileName)
        return names
      })
      setResult(next)
      setLoading(false)
    }).catch(cause => {
      if (!active) return
      setError(cause instanceof ApiError ? cause.message : '暂时无法加载文件，请重试。')
      setLoading(false)
    })
    return () => { active = false }
  }, [token, query, refreshKey, revision])

  function search() {
    if (disabled) return
    const name = draftName.trim()
    if (query.name !== name || query.page !== 1) setQuery({ name, page: 1 })
  }

  function toggle(id: string) {
    if (disabled) return
    onChange(selected.has(id) ? selectedIds.filter(selectedId => selectedId !== id) : [...selectedIds, id])
  }

  const lastPage = result ? Math.max(1, Math.ceil(result.total / result.size)) : 1
  const loadingFiles = loading || searchPending

  return (
    <div className="file-picker" role="group" aria-label="选择已有文件">
      <label className="file-picker-search-label" htmlFor={searchId}>搜索账号文件</label>
      <div className="file-picker-search">
        <Search size={16} aria-hidden="true" />
        <input id={searchId} type="search" placeholder="按文件名搜索" disabled={disabled}
          aria-controls={resultsId} value={draftName} onChange={event => setDraftName(event.target.value)}
          onKeyDown={event => {
            if (event.key === 'Enter' && !event.nativeEvent.isComposing) {
              event.preventDefault()
              search()
            }
          }} />
        <button type="button" className="button secondary" disabled={disabled} onClick={search}>搜索</button>
      </div>
      <div className="file-picker-results" id={resultsId}>
        {loadingFiles ? <p className="file-picker-state" role="status"><LoaderCircle className="spin" size={17} aria-hidden="true" />正在加载文件</p>
          : error ? <div className="file-picker-state file-picker-state--error" role="alert"><CircleAlert size={16} aria-hidden="true" />{error}
            <button type="button" className="text-button" disabled={disabled} onClick={() => setRevision(value => value + 1)}>重试</button>
          </div> : !result?.records.length ? <p className="file-picker-state" role="status"><Files size={17} aria-hidden="true" />
            {query.name ? '未找到匹配的文件' : '账号中还没有可用文件'}
          </p> : (
            <ul className="file-picker-files">
              {result.records.map(file => {
                const alreadyLinked = knowledgeBaseId !== undefined && file.references.some(reference => reference.knowledgeBaseId === knowledgeBaseId)
                return <li key={file.id}>
                  <label className="file-picker-option" data-linked={alreadyLinked}>
                    <input type="checkbox" checked={selected.has(file.id) && !alreadyLinked} disabled={disabled || alreadyLinked}
                      onChange={() => toggle(file.id)} />
                    <span className="file-picker-icon"><FileText size={16} aria-hidden="true" /></span>
                    <span className="file-picker-file">
                      <strong>{file.fileName}</strong>
                      <small>{file.format === 'MARKDOWN' ? 'MD' : file.format} · {fileSize(file.sizeBytes)}</small>
                    </span>
                    {alreadyLinked && <span className="file-picker-linked">已在本库</span>}
                  </label>
                </li>
              })}
            </ul>
          )}
        {result && result.total > result.size && !error && <nav className="file-picker-pages" aria-label="文件选择分页">
          <span>共 {result.total} 个文件</span>
          <div>
            <button type="button" className="icon-button" aria-label="文件上一页" disabled={disabled || loadingFiles || query.page <= 1}
              onClick={() => setQuery(current => ({ ...current, page: current.page - 1 }))}><ChevronLeft size={16} aria-hidden="true" /></button>
            <span aria-live="polite">{query.page} / {lastPage}</span>
            <button type="button" className="icon-button" aria-label="文件下一页" disabled={disabled || loadingFiles || query.page >= lastPage}
              onClick={() => setQuery(current => ({ ...current, page: current.page + 1 }))}><ChevronRight size={16} aria-hidden="true" /></button>
          </div>
        </nav>}
      </div>
      <div className="file-picker-selection">
        <span role="status">已选 {selected.size} 个文件</span>
        {selected.size > 0 && <details>
          <summary>查看已选</summary>
          <ul>{[...selected].map(id => <li key={id}>
            <span>{knownNames.get(id) ?? id}</span>
            <button type="button" className="icon-button" disabled={disabled} aria-label={`取消选择 ${knownNames.get(id) ?? id}`}
              onClick={() => toggle(id)}><X size={15} aria-hidden="true" /></button>
          </li>)}</ul>
        </details>}
      </div>
    </div>
  )
}
