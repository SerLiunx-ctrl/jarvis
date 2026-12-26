import { useCan } from '../access'
import { useEffect, useRef, useState } from 'react'
import { ChevronLeft, ChevronRight, Cloud, FolderSync, GitBranch, Globe, LoaderCircle, Pencil, Plus, RefreshCw, Trash2 } from 'lucide-react'
import { api, request, type PageResult } from '../api'
import { Modal } from './Dialogs'
import './DataSourcesPanel.css'

const path = '/data-sources'
const types = { WEB: '网页 / URL', GIT: 'Git 仓库', S3: 'S3 存储桶', WEBDAV: 'WebDAV 目录' }
const icons = { WEB: Globe, GIT: GitBranch, S3: Cloud, WEBDAV: FolderSync }
const statuses = { QUEUED: '等待同步', RUNNING: '同步中', SUCCESS: '同步成功', FAILED: '同步失败' }
type SourceType = keyof typeof types
type Source = {
  id: string; name: string; knowledgeBaseId: string | null; sourceType: SourceType; location: string
  connectionName: string | null; intervalMinutes: number; status: keyof typeof statuses; finishedAt: string | null
  nextRunAt: string | null; message: string | null
}
type Options = { allowedHosts: string[]; connections: { name: string; sourceType: SourceType }[] }
type Props = { token: string; knowledgeBaseId?: string; onSynced?: () => void }
const waiting = (item: Source) => item.status === 'QUEUED' || item.status === 'RUNNING'
const time = (value: string) => new Date(value).toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })

export function DataSourcesPanel({ token, knowledgeBaseId, onSynced }: Props) {
  const canUpload = useCan()('document:upload')
  const [page, setPage] = useState(1)
  const [data, setData] = useState<PageResult<Source>>()
  const [edit, setEdit] = useState<Source | 'new'>()
  const [remove, setRemove] = useState<Source>()
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [refresh, setRefresh] = useState(0)
  const completed = useRef(new Map<string, string | null>())
  const notify = useRef(onSynced)
  notify.current = onSynced

  useEffect(() => {
    let active = true
    let timer = 0
    async function load() {
      try {
        const result = await request<PageResult<Source>>(path, { token, query: { knowledgeBaseId, page, size: 10 } })
        if (!active) return
        if (!result.records.length && page > 1) { setPage(page - 1); return }
        setData(result)
        const updated = result.records.some(item => item.status === 'SUCCESS' && completed.current.has(item.id)
          && completed.current.get(item.id) !== item.finishedAt)
        result.records.forEach(item => completed.current.set(item.id, item.finishedAt))
        if (updated) notify.current?.()
        timer = window.setTimeout(load, result.records.some(waiting) ? 2500 : 30000)
      } catch (e) {
        if (active) setError(e instanceof Error ? e.message : '无法读取数据源')
      }
    }
    load()
    return () => { active = false; window.clearTimeout(timer) }
  }, [token, knowledgeBaseId, page, refresh])

  function reload() {
    setError('')
    setRefresh(value => value + 1)
  }

  async function run(item: Source, action: 'remove' | 'sync') {
    setPending(true)
    setRemove(undefined)
    try {
      if (action === 'remove') {
        await request(path, { token, method: 'DELETE', query: { sourceId: item.id } })
      } else {
        await request(path + '/sync', { token, method: 'POST', json: { sourceId: item.id } })
      }
      reload()
    } catch (e) {
      setError(e instanceof Error ? e.message : '操作失败，请重试')
    } finally {
      setPending(false)
    }
  }

  return <section className="sources-panel" aria-label="数据源同步">
    <header>
      <div><h2>{knowledgeBaseId ? '数据源同步' : '同步任务'}</h2><p>{knowledgeBaseId ? '同步内容自动加入当前知识库。' : '网页和远程文档导入文件库，可同时加入指定知识库。'}</p></div>
      <div className="sources-actions">
        <button className="icon-button" aria-label="刷新数据源" onClick={reload}><RefreshCw size={16}/></button>
        {canUpload && <button className="button primary" onClick={() => setEdit('new')}><Plus size={16}/>添加数据源</button>}
      </div>
    </header>
    {error && <p role="alert" className="form-error">{error}</p>}
    {!data && !error && <p role="status">正在加载数据源…</p>}
    {!data?.total && data && <div className="sources-empty">
      <FolderSync size={32}/>
      <strong>还没有数据源</strong>
      <p>支持网页、Git 分支归档、S3 和 WebDAV。可只导入一次，也可定时同步。</p>
    </div>}
    {data?.records.map(item => {
      const Icon = icons[item.sourceType]
      return <article className="source-row" key={item.id}>
        <Icon size={20}/>
        <div>
          <strong>{item.name}</strong> <span className={'source-status ' + item.status}>
            {waiting(item) && <LoaderCircle size={13} className="spin"/>}{statuses[item.status]}</span>
          <p>{types[item.sourceType]} · {item.connectionName ? '连接 ' + item.connectionName : item.location}</p>
          <p>{item.intervalMinutes ? `每 ${item.intervalMinutes} 分钟` : '手动同步'}
            {!knowledgeBaseId && (item.knowledgeBaseId ? ' · 同步至知识库' : ' · 仅文件库')}
            {item.finishedAt && ' · 上次 ' + time(item.finishedAt)}
            {item.nextRunAt && !waiting(item) && ' · 下次 ' + time(item.nextRunAt)}</p>
          {item.message && <p>{item.message}</p>}
        </div>
        <div className="sources-actions">
          {canUpload && <button className="button secondary" disabled={pending || waiting(item)} onClick={() => run(item, 'sync')}>立即同步</button>}
          <button className="icon-button" aria-label={'设置 ' + item.name} onClick={() => setEdit(item)}><Pencil size={16}/></button>
          <button className="icon-button" disabled={pending} aria-label={'移除 ' + item.name} onClick={() => setRemove(item)}><Trash2 size={16}/></button>
        </div>
      </article>
    })}
    {!!data?.total && <div className="pagination">
      共 {data.total} 个
      <button className="icon-button" aria-label="上一页" disabled={page <= 1} onClick={() => setPage(page - 1)}><ChevronLeft size={16}/></button>
      {page} / {Math.ceil(data.total / data.size)}
      <button className="icon-button" aria-label="下一页" disabled={page * data.size >= data.total} onClick={() => setPage(page + 1)}><ChevronRight size={16}/></button>
    </div>}
    {edit && (edit !== 'new' || canUpload) && <SourceEditor token={token} knowledgeBaseId={knowledgeBaseId} source={edit === 'new' ? undefined : edit}
      onClose={() => setEdit(undefined)} onSave={saved => {
        if (edit === 'new') { completed.current.set(saved.id, null); setPage(1) }
        setEdit(undefined)
        reload()
      }}/>}
    {remove && <Modal title="移除数据源" onClose={() => setRemove(undefined)}>
      <h2>移除数据源</h2>
      <p className="modal-lead">将停止同步「{remove.name}」。已导入的文件、版本和知识库引用都会保留。</p>
      <div className="modal-actions">
        <button className="button secondary" onClick={() => setRemove(undefined)}>取消</button>
        <button className="button primary" onClick={() => run(remove, 'remove')}>确认移除</button>
      </div>
    </Modal>}
  </section>
}

function SourceEditor({ token, knowledgeBaseId, source, onSave, onClose }: Props & {
  source?: Source; onSave: (value: Source) => void; onClose: () => void
}) {
  const [options, setOptions] = useState<Options>()
  const [name, setName] = useState(source?.name ?? '')
  const [type, setType] = useState<SourceType>(source?.sourceType ?? 'WEB')
  const [alias, setAlias] = useState('')
  const [location, setLocation] = useState('')
  const [interval, setInterval] = useState(String(source?.intervalMinutes ?? 0))
  const [target, setTarget] = useState(knowledgeBaseId || '')
  const [libraries, setLibraries] = useState<{ id: string; name: string }[]>([])
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const title = source ? '数据源设置' : '添加数据源'
  const listLibraries = useCan()('kb:list')

  useEffect(() => {
    if (source) return
    let active = true
    async function load() {
      const result = await request<Options>(path + '/options', { token })
      if (!active) return
      setOptions(result)
      if (knowledgeBaseId || !listLibraries) return
      const items: { id: string; name: string }[] = []
      for (let page = 1; active; page++) {
        const data = await api.listKnowledgeBases(token, { page, size: 100 })
        items.push(...data.records)
        if (!data.records.length || items.length >= data.total) break
      }
      if (active) setLibraries(items)
    }
    load().catch(e => { if (active) setError(e.message || '无法读取连接设置') })
    return () => { active = false }
  }, [token, knowledgeBaseId, source, listLibraries])

  const connections = options?.connections.filter(item => item.sourceType === type) ?? []
  const publicAllowed = type !== 'S3' && !!options?.allowedHosts.length
  const ready = source || (alias ? connections.some(item => item.name === alias) : publicAllowed)
  return <Modal title={title} onClose={() => { if (!pending) onClose() }} wide>
    <h2>{title}</h2>
    <p className="modal-lead">按远端路径复用文件，内容变化时创建新版本，所有引用一起更新。远端删除的文件仍会保留。</p>
    <form className="modal-form source-editor" onSubmit={async event => {
      event.preventDefault()
      if (pending || !ready) return
      setPending(true)
      setError('')
      try {
        const common = { name: name.trim(), intervalMinutes: Number(interval) }
        const json = source ? { ...common, sourceId: source.id } : {
          ...common, knowledgeBaseId: target || undefined, sourceType: type,
          location: alias ? undefined : location.trim(), connectionName: alias || undefined,
        }
        onSave(await request<Source>(path, { token, method: source ? 'PUT' : 'POST', json }))
      } catch (e) {
        setPending(false)
        setError(e instanceof Error ? e.message : '保存失败，请重试')
      }
    }}>
      <label>名称<input required maxLength={100} value={name} onChange={e => setName(e.target.value)} placeholder="例如 产品手册"/></label>
      {!source && <>
        <div className="form-grid">
          <label>类型<select value={type} onChange={e => {
            const next = e.target.value as SourceType
            setType(next)
            setLocation('')
            setAlias(next === 'S3' || !options?.allowedHosts.length ? options?.connections.find(c => c.sourceType === next)?.name || '' : '')
          }}>{Object.entries(types).map(([key, label]) => <option value={key} key={key}>{label}</option>)}</select></label>
          <label>连接<select value={alias} onChange={e => setAlias(e.target.value)}>
            <option value="" disabled={!publicAllowed}>{publicAllowed ? '公开 HTTPS 地址' : '选择服务端连接'}</option>
            {connections.map(c => <option value={c.name} key={c.name}>{c.name}</option>)}
          </select></label>
        </div>
        {!alias && publicAllowed && <label>来源地址<input type="url" required pattern="https://.*" maxLength={1400} value={location}
          onChange={e => setLocation(e.target.value)} placeholder={type === 'GIT' ? 'https://codeload.github.com/org/repo/zip/refs/heads/main'
            : type === 'WEBDAV' ? 'https://dav.example.org/docs/' : 'https://example.org/guide'}/>
          <small>允许的主机 {options?.allowedHosts.join('、')}。请填写无凭据、查询参数和重定向的最终地址。</small>
          {type === 'GIT' && <small>使用 GitHub 或 GitLab 等提供的分支 ZIP 归档直链，按仓库内文件路径同步。</small>}
        </label>}
        {!publicAllowed && !connections.length && options && <small role="status">
          服务器尚未开放{types[type]}。请联系管理员为当前账号配置只读连接{type !== 'S3' && '，或将目标主机加入公开地址白名单'}。
        </small>}
        {!knowledgeBaseId && <label>导入位置<select value={target} onChange={e => setTarget(e.target.value)}>
          <option value="">仅文件库</option>
          {libraries.map(lib => <option key={lib.id} value={lib.id}>文件库和「{lib.name}」</option>)}
        </select></label>}
      </>}
      <label>同步间隔（分钟）<input type="number" min={0} max={43200} required value={interval} onChange={e => setInterval(e.target.value)}/>
        <small>0 表示仅手动同步，定时同步可设 5 至 43200 分钟。添加后立即导入一次。</small>
      </label>
      {error && <p role="alert" className="form-error">{error}</p>}
      <div className="modal-actions">
        <button type="button" className="button secondary" disabled={pending} onClick={onClose}>取消</button>
        <button className="button primary" disabled={pending || !ready || (Number(interval) > 0 && Number(interval) < 5)}>
          {source ? '保存设置' : '添加并同步'}
        </button>
      </div>
    </form>
  </Modal>
}
