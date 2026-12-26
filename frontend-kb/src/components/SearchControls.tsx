import { useEffect, useRef, useState } from 'react'
import { ChevronLeft, ChevronRight, X } from 'lucide-react'
import { api, DOCUMENT_FORMAT_LABELS, type KnowledgeBaseSummary, type KnowledgeDocumentResponse,
  type KnowledgeDocumentChunkResponse, type PageResult } from '../api'
import type { Strategy, Filters } from './searchApi'
import { Properties } from './FlowPanels'
import { useCan } from '../access'
import './SearchTools.css'

export const modes = { HYBRID: '混合', VECTOR: '向量', KEYWORD: '关键词' }
export const channels: Record<string, string> = { TITLE: '标题', BODY: '正文', VECTOR: '向量' }

export function reason(error: unknown) {
  return error instanceof Error ? error.message : '请求失败，请重试'
}

export function Pager({ data, onPage }: {
  data?: Pick<PageResult<unknown>, 'page' | 'size' | 'total'>; onPage: (n: number) => void
}) {
  if (!data || data.total <= data.size) return null
  const total = Math.ceil(data.total / data.size)
  return <span className="sl-row sl-muted">
    <button type="button" className="icon-button" aria-label="上一页" disabled={data.page <= 1}
      onClick={() => onPage(data.page - 1)}><ChevronLeft size={15} /></button>
    {data.page} / {total}
    <button type="button" className="icon-button" aria-label="下一页" disabled={data.page >= total}
      onClick={() => onPage(data.page + 1)}><ChevronRight size={15} /></button>
  </span>
}

function toggle(ids: string[], id: string) {
  return ids.includes(id) ? ids.filter(item => item !== id) : [...ids, id]
}

export function LibraryPicker({ token, value, onChange, single, autoSelect = true, onLibraries }: {
  token: string; value: string[]; onChange: (ids: string[]) => void; single?: boolean; autoSelect?: boolean
  onLibraries?: (libraries: KnowledgeBaseSummary[]) => void
}) {
  const [page, setPage] = useState(1)
  const [name, setName] = useState('')
  const [data, setData] = useState<PageResult<KnowledgeBaseSummary>>()
  const [names, setNames] = useState<Record<string, string>>({})
  const [error, setError] = useState('')
  const initialized = useRef(!autoSelect || !!value.length)
  useEffect(() => {
    let live = true
    setData(undefined)
    setError('')
    const timer = setTimeout(() => {
      void api.listKnowledgeBases(token, { page, size: 8, name: name.trim() || undefined }).then(result => {
        if (!live) return
        setData(result)
        onLibraries?.(result.records)
        setNames(current => ({ ...current, ...Object.fromEntries(result.records.map(k => [k.id, k.name])) }))
        if (!initialized.current && result.records.length && !name) {
          initialized.current = true
          onChange([result.records[0].id])
        }
      }).catch(err => { if (live) setError(reason(err)) })
    }, name ? 200 : 0)
    return () => { live = false; clearTimeout(timer) }
  }, [token, page, name])
  const offPage = value.filter(id => !data?.records.some(item => item.id === id))
  return <div className="sl-stack">
    <div className="sl-spread"><strong>{single ? '选择知识库' : '检索范围'}</strong>
      {!single && <button className="text-button" type="button" disabled={!value.length}
        onClick={() => onChange([])}>清空已选 ({value.length})</button>}</div>
    <input aria-label="筛选检索范围" type="search" value={name} placeholder="按知识库名称查找" onChange={event => {
      setName(event.target.value)
      setPage(1)
    }} />
    {offPage.length > 0 && <div className="sl-row">{offPage.map(id =>
      <button className="sl-chip" title={id} key={id} type="button" disabled={single}
        onClick={() => onChange(toggle(value, id))}>{names[id] || id.slice(0, 8)} {!single && <X size={12}/>}</button>)}</div>}
    <div className="sl-list">
      {error ? <p role="alert">{error}</p> : !data ? <small>正在读取…</small>
        : !data.records.length ? <small>未找到知识库</small>
          : data.records.map(item => <label className="sl-option" key={item.id}>
            <input type={single ? 'radio' : 'checkbox'} checked={value.includes(item.id)}
              onChange={() => { initialized.current = true; onChange(single ? [item.id] : toggle(value, item.id)) }} />
            <span title={item.name}>{item.name}</span><small>{item.documentCount} 篇</small>
          </label>)}
    </div>
    <Pager data={data} onPage={setPage} />
  </div>
}

export function StrategyFields({ value, onChange, expanded = false }: {
  value: Strategy; onChange: (strategy: Strategy) => void; expanded?: boolean
}) {
  const number = (field: 'topK' | 'minScore' | 'titleWeight' | 'keywordWeight' | 'vectorWeight' | 'contextWindow',
    label: string, min: number, max: number, step: number | 'any' = 1) => <label>{label}
    <input type="number" inputMode={step === 1 ? 'numeric' : 'decimal'} min={min} max={max} step={step}
      value={value[field] ?? ''} placeholder="继承" onChange={e => onChange({ ...value,
        [field]: e.target.value === '' ? undefined : e.target.valueAsNumber })} />
  </label>
  return <div className="sl-stack">
    <div className="sl-segments" role="group" aria-label="检索模式">
      {Object.entries({ '': '继承', ...modes }).map(([mode, label]) =>
        <button type="button" key={mode} aria-pressed={(value.mode || '') === mode}
          onClick={() => onChange({ ...value, mode: (mode || undefined) as Strategy['mode'] })}>{label}</button>)}
    </div>
    <div className="sl-grid">
      {number('topK', '返回条数 · Top K', 1, 20)}
      {number('minScore', '最低相关性', 0, 1, 'any')}
    </div>
    <details open={expanded || undefined}>
      <summary>权重、重排与上下文</summary>
      <div className="sl-grid">
        {number('vectorWeight', '向量权重', 0, 100, 'any')}
        {number('keywordWeight', '正文权重', 0, 100, 'any')}
        {number('titleWeight', '标题权重', 0, 100, 'any')}
        {number('contextWindow', '前后各扩展切片', 0, 5)}
        <label>重排模型<select value={value.rerankModel ?? ''}
          onChange={e => onChange({ ...value, rerankModel: (e.target.value || undefined) as Strategy['rerankModel'] })}>
          <option value="">继承</option><option value="LOCAL">本地相关性</option><option value="RRF">加权 RRF</option>
        </select></label>
        <label>重复切片<select value={String(value.deduplicate ?? '')}
          onChange={e => onChange({ ...value, deduplicate: e.target.value === '' ? undefined : e.target.value === 'true' })}>
          <option value="">继承</option><option value="true">去重</option><option value="false">保留</option>
        </select></label>
      </div>
      <small>权重为 0 时关闭该通道。相关性范围 0–1，前后各可扩展 0–5 片。</small>
    </details>
  </div>
}

export function TargetPicker({ token, ids, docs, chunks, onChange, names }: {
  token: string; ids: string[]; docs: string[]; chunks?: string[]; onChange: (docs: string[], chunks: string[]) => void
  names?: Record<string, string>
}) {
  const [library, setLibrary] = useState(ids[0] || '')
  const [page, setPage] = useState(1)
  const [chunkPage, setChunkPage] = useState(1)
  const [doc, setDoc] = useState('')
  const [documents, setDocuments] = useState<PageResult<KnowledgeDocumentResponse>>()
  const [pieces, setPieces] = useState<PageResult<KnowledgeDocumentChunkResponse>>()
  const [error, setError] = useState('')
  const [labels, setLabels] = useState<Record<string, string>>({})
  const [name, setName] = useState('')
  const active = ids.includes(library) ? library : ids[0]
  const can = useCan()
  const readDocuments = can('document:read')
  const readChunks = can('chunk:read')
  useEffect(() => {
    setDocuments(undefined)
    setDoc('')
    setError('')
    if (!active || !readDocuments) return
    let live = true
    const timer = setTimeout(() => {
      void api.listDocuments(token, active, { page, size: 20, name: name.trim() || undefined }).then(result => {
        if (!live) return
        setDocuments(result)
        setLabels(old => ({ ...old, ...Object.fromEntries(result.records.map(d => [d.id, d.fileName])) }))
      }).catch(err => { if (live) setError(reason(err)) })
    }, 180)
    return () => { live = false; clearTimeout(timer) }
  }, [token, active, page, name, readDocuments])
  useEffect(() => {
    setPieces(undefined)
    if (!active || !doc || !chunks || !readChunks || !readDocuments) return
    let live = true
    setError('')
    void api.listChunks(token, active, doc, { page: chunkPage, size: 20 }).then(result => {
      if (!live) return
      setPieces(result)
      setLabels(old => ({ ...old, ...Object.fromEntries(result.records.map(p => [p.id, (old[doc] || '') + ' #' + (p.chunkIndex + 1)])) }))
    }).catch(err => { if (live) setError(reason(err)) })
    return () => { live = false }
  }, [token, active, doc, chunkPage, readChunks, readDocuments])
  if (!readDocuments) return null
  return <div className="sl-stack">
    {ids.length > 1 && <label>选择范围内的知识库<select value={active}
      onChange={e => { setLibrary(e.target.value); setPage(1) }}>
      {ids.map((id, i) => <option key={id} value={id}>{names?.[id] || '知识库 ' + (i + 1) + ' · ' + id.slice(0, 8)}</option>)}
    </select></label>}
    {active ? <>
      <input type="search" placeholder="按文档名查找" aria-label="筛选文档" value={name}
        onChange={e => { setName(e.target.value); setPage(1) }} />
      <select aria-label="选择文档" value={doc} onChange={e => {
        const id = e.target.value
        setChunkPage(1)
        if (chunks) setDoc(id)
        else if (id) onChange(toggle(docs, id), [])
      }}>
        <option value="">{documents?.records.length === 0 ? '暂无文档' : '选择文档'}</option>
        {documents?.records.map(d => <option value={d.id} key={d.id}>{docs.includes(d.id) ? '✓ ' : ''}{d.fileName}</option>)}
      </select>
      <Pager data={documents} onPage={setPage}/>
      {chunks && doc && <>
        <button type="button" className="button secondary" onClick={() => onChange(toggle(docs, doc), chunks)}>
          {docs.includes(doc) ? '移除预期文档' : '将整篇文档设为预期'}
        </button>
        {readChunks && <select aria-label="指定预期切片" value="" onChange={e => { if (e.target.value) onChange(docs, toggle(chunks, e.target.value)) }}>
          <option value="">或选择预期切片</option>
          {pieces?.records.map(c => <option key={c.id} value={c.id}>{chunks.includes(c.id) ? '✓ ' : ''}#{c.chunkIndex + 1} {c.content.slice(0, 48)}</option>)}
        </select>}
        {readChunks && <Pager data={pieces} onPage={setChunkPage}/>}
      </>}
    </> : <small>请先选择知识库。</small>}
    {error && <p role="alert">{error}</p>}
    <div className="sl-row">
      {[...docs, ...(chunks || [])].map(id => <button key={id} type="button" className="sl-chip" title={id}
        onClick={() => docs.includes(id) ? onChange(toggle(docs, id), chunks ?? []) : onChange(docs, toggle(chunks || [], id))}>
        {labels[id] || (docs.includes(id) ? '文档 ' : '切片 ') + id.slice(0, 8)}<X size={12}/></button>)}
    </div>
  </div>
}

function localDate(value?: string) {
  if (!value) return ''
  const date = new Date(value)
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
}

function MetadataFields({value,onChange}:{value?:Record<string,string>;onChange:(data:Record<string,string>)=>void}){
  const [rows,setRows]=useState<string[][]>(()=>Object.entries(value??{}))
  const local=useRef(value)
  useEffect(()=>{
    if(local.current!==value){setRows(Object.entries(value??{}));local.current=value}
  },[value])
  return <details><summary>自定义属性 ({rows.length})</summary>
    <Properties items={rows} onChange={next=>{
      setRows(next)
      const fields=Object.fromEntries(next.map(([key,v])=>[key.trim(),v.trim()]))
      if(Object.keys(fields).length!==next.length)fields['']=''
      local.current=fields
      onChange(fields)
    }}/>
    {rows.length>0&&<small>多项条件需全部匹配。属性名不能重复。</small>}
  </details>
}

export function FilterFields({ token, ids, value, onChange, names }: {
  token: string; ids: string[]; value: Filters; onChange: (filters: Filters) => void
  names?: Record<string, string>
}) {
  return <div className="sl-stack">
    <MetadataFields value={value.metadata} onChange={metadata=>onChange({...value,metadata})}/>
    <label>文件标签<input placeholder="多个标签用逗号分隔" value={value.tags?.join(',') ?? ''}
      onChange={e => onChange({ ...value, tags: e.target.value.split(/[,，]/) })}/></label>
    <div className="sl-row">
      {Object.entries(DOCUMENT_FORMAT_LABELS).map(([code, label]) => <button type="button" className="sl-chip"
        aria-pressed={value.formats?.includes(code) || false} key={code}
        onClick={() => onChange({ ...value, formats: toggle(value.formats || [], code) })}>{label}</button>)}
    </div>
    <label>入库起始时间<input type="datetime-local" value={localDate(value.from)}
      onChange={e => onChange({ ...value, from: e.target.value ? new Date(e.target.value).toISOString() : undefined })}/></label>
    <label>截止时间（不含）<input type="datetime-local" value={localDate(value.to)}
      onChange={e => onChange({ ...value, to: e.target.value ? new Date(e.target.value).toISOString() : undefined })}/></label>
    <details><summary>限定文档 ({value.documentIds?.length ?? 0})</summary>
      <TargetPicker token={token} ids={ids} names={names} docs={value.documentIds || []}
        onChange={documentIds => onChange({ ...value, documentIds })} />
    </details>
  </div>
}

export function cleanFilters(filters: Filters): Filters {
  return { ...filters, tags: filters.tags?.map(t => t.trim()).filter(Boolean) }
}
