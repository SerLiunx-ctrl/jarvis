import { useEffect, useState } from 'react'
import { Activity, CheckCircle2, ChevronRight, Cpu, History, Pencil, Plus, RefreshCw, Search, Settings2, Trash2 } from 'lucide-react'
import { request, type EmbeddingProvider, type PageResult } from '../api'
import { message, useCan } from '../access'
import { Modal } from './Dialogs'
import { kinds, useModelChoices, type ModelKind, type Choice } from './ModelChoices'
import { Pager } from './SearchControls'
import './ModelsPanel.css'

type Config = { endpoint: string; timeoutSeconds: number; concurrency: number; unitPrice: number; enabled: boolean }
type Item = Config & { model: Choice; hasKey: boolean; lastCheck: string | null; healthy: boolean | null; calls: number; amount: number }
type Call = { id: string; name: string; kind: ModelKind; operation: string; provider: string; elapsedMs: number; units: number; amount: number; success: boolean; createdAt: string }
type Intelligence = {
  knowledgeBaseId: string; chatModelId: string | null; rerankModelId: string | null; visionModelId: string | null; ocrModelId: string | null
  rewrite: boolean; semantic: boolean; semanticThreshold: number; parentChildren: number; incremental: boolean
}

const path = '/admin/models'
const money = (value: number) => '¥' + value.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 9 })
const time = (value: string) => new Date(value).toLocaleString('zh-CN', { hour12: false })
const typeOptions = Object.entries(kinds).map(([value, label]) => <option value={value} key={value}>{label}</option>)

function ModelForm({ token, item, close, saved }: { token: string; item?: Item; close: () => void; saved: () => void }) {
  const [kind, setKind] = useState<ModelKind>(item?.model.kind ?? 'EMBEDDING')
  const [provider, setProvider] = useState<EmbeddingProvider>(item?.model.provider ?? 'ollama')
  const [endpoint, setEndpoint] = useState(item?.endpoint ?? '')
  const [name, setName] = useState(item?.model.name ?? '')
  const [choices, setChoices] = useState<string[]>()
  const [clearKey, setClearKey] = useState(false)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  async function discover() {
    setBusy(true); setError('')
    try {
      const values = await request<string[]>(path + '/discover', { token, method: 'POST', json: { endpoint } })
      setChoices(values)
    } catch (e) { setError(message(e)) } finally { setBusy(false) }
  }
  async function save(values: FormData) {
    setBusy(true); setError('')
    try {
      await request(path, { token, method: item ? 'PUT' : 'POST', json: {
        id: item?.model.id, kind, provider, endpoint, name, clearKey, apiKey: values.get('apiKey'),
        dimensions: kind === 'EMBEDDING' ? item?.model.dimensions ?? Number(values.get('dimensions')) : null,
        timeoutSeconds: Number(values.get('timeoutSeconds')), concurrency: Number(values.get('concurrency')),
        unitPrice: Number(values.get('unitPrice')), enabled: values.has('enabled'),
      } })
      saved()
    } catch (e) { setError(message(e)) } finally { setBusy(false) }
  }
  const title = item ? '编辑模型' : '注册模型'
  return <Modal title={title} onClose={() => { if (!busy) close() }} wide>
    <h2>{title}</h2>
    <p className="modal-lead">{item ? '名称、类型、供应商及维度绑定到已有索引。如需更换，请注册新模型。' : '只有部署时允许的服务地址才能访问。注册后可通过健康检测验证模型。'}</p>
    <form className="modal-form" onSubmit={e => { e.preventDefault(); void save(new FormData(e.currentTarget)) }}>
      <div className="form-grid">
        <label>模型类型<select disabled={!!item} value={kind} onChange={e => setKind(e.target.value as ModelKind)}>{typeOptions}</select></label>
        <label>供应商<select disabled={!!item || busy} value={provider} onChange={e => {
          setProvider(e.target.value as EmbeddingProvider); setChoices(undefined); setName('')
          setEndpoint('')
        }}>
          <option value="ollama">Ollama</option><option value="openai-compatible">OpenAI 兼容</option>
        </select></label>
      </div>
      <label>服务地址<input required={provider !== 'ollama'} type="url" maxLength={1024} value={endpoint} disabled={busy}
        placeholder={provider === 'ollama' ? '留空使用服务器配置的 Ollama 地址' : 'https://example.com/v1'}
        onChange={e => { setEndpoint(e.target.value); setChoices(undefined) }} /></label>
      {!item && provider === 'ollama' && <div className="mc-row">
        <button type="button" className="button secondary" disabled={busy} onClick={discover}><Search size={15}/>发现 Ollama 模型</button>
        {choices && (choices.length ? <select aria-label="已安装的模型" className="mc-choice" value={choices.includes(name) ? name : ''} onChange={e => setName(e.target.value)}>
          <option value="" disabled>选择已安装模型（{choices.length}）</option>
          {choices.map(value => <option key={value}>{value}</option>)}
        </select> : <small>该服务暂未安装模型</small>)}
      </div>}
      <div className="form-grid">
        <label>模型名称<input required maxLength={180} disabled={!!item} value={name} onChange={e => setName(e.target.value)} /></label>
        {kind === 'EMBEDDING' && <label>向量维度<input required name="dimensions" type="number" min={1} max={16000} disabled={!!item}
          defaultValue={item?.model.dimensions ?? ''} placeholder="按模型实际维度填写" /></label>}
      </div>
      <label>API 密钥（可选）<input type="password" name="apiKey" autoComplete="new-password" disabled={clearKey}
        placeholder={item?.hasKey ? '已加密保存，留空保留原密钥' : '如需认证请填写密钥'} /></label>
      {item?.hasKey && <label className="mc-check"><input type="checkbox" checked={clearKey} onChange={e => setClearKey(e.target.checked)} />清除已保存的密钥</label>}
      <div className="form-grid">
        <label>超时（秒）<input required name="timeoutSeconds" type="number" min={1} max={180} defaultValue={item?.timeoutSeconds ?? 60} /></label>
        <label>最大并发数<input required name="concurrency" type="number" min={1} max={256} defaultValue={item?.concurrency ?? 2} /></label>
        <label>每千输入字符单价（元）<input required name="unitPrice" type="number" min={0} max={999999999} step="0.000001" defaultValue={item?.unitPrice ?? 0} /></label>
        <label className="mc-check"><input type="checkbox" name="enabled" defaultChecked={item?.enabled ?? true} />启用模型</label>
      </div>
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="modal-actions">
        <button type="button" className="button secondary" disabled={busy} onClick={close}>取消</button>
        <button className="button primary" disabled={busy}>{item ? '保存更改' : '注册模型'}</button>
      </div>
    </form>
  </Modal>
}

function ModelCalls({ token, model, close }: { token: string; model?: Choice; close: () => void }) {
  const [page, setPage] = useState(1)
  const [data, setData] = useState<PageResult<Call>>()
  const [error, setError] = useState('')
  useEffect(() => {
    let live = true
    request<PageResult<Call>>(path + '/calls', { token, query: { page, size: 10, modelId: model?.id } })
      .then(d => { if (live) { setData(d); setError('') } }).catch(e => { if (live) setError(message(e)) })
    return () => { live = false }
  }, [token, page, model?.id])
  return <Modal title="调用记录" onClose={close} wide>
    <h2>调用记录</h2>
    <p className="modal-lead">{model?.name ?? '全部模型'} · 保留近 90 天的记录。费用按输入字符估算，每张图片额外折算 1,000 字符。</p>
    {error && <p className="form-error" role="alert">{error}</p>}
    {data && <><div className="mc-table"><table><thead><tr>
      <th>调用时间</th><th>模型</th><th>操作</th><th>结果</th><th>耗时</th><th>输入字符</th><th>估算费用</th>
    </tr></thead><tbody>
      {data.records.map(c => <tr key={c.id}>
        <td>{time(c.createdAt)}</td><td>{c.name}<small>{kinds[c.kind]} · {c.provider}</small></td><td>{c.operation}</td>
        <td className={c.success ? 'mc-ok' : 'mc-fail'}>{c.success ? '成功' : '失败'}</td>
        <td>{c.elapsedMs} ms</td><td>{c.units}</td><td>{money(c.amount)}</td></tr>)}
      {!data.total && <tr><td colSpan={7}>暂无调用记录</td></tr>}
    </tbody></table></div>
    <div className="mc-foot">共 {data.total} 条<Pager data={data} onPage={setPage}/></div></>}
  </Modal>
}

export function ModelsPanel({ token }: { token: string }) {
  const [edit, setEdit] = useState<Item | null>()
  const [logs, setLogs] = useState<Choice | null>()
  const [query, setQuery] = useState({ kind: '', name: '', page: 1 })
  const [reload, setReload] = useState(0)
  const [data, setData] = useState<PageResult<Item>>()
  const [error, setError] = useState('')
  const [pending, setPending] = useState('')
  const [loading, setLoading] = useState(true)
  const refresh = () => setReload(v => v + 1)
  useEffect(() => {
    let live = true
    setLoading(true)
    request<PageResult<Item>>(path, { token, query: { page: query.page, size: 12, kind: query.kind || undefined, name: query.name || undefined } })
      .then(d => { if (live) {
        if (d.page > 1 && !d.records.length) setQuery(q => ({ ...q, page: 1 }))
        else { setData(d); setError('') }
      } }).catch(e => { if (live) setError(message(e)) }).finally(() => { if (live) setLoading(false) })
    return () => { live = false }
  }, [token, query, reload])

  async function action(id: string, check: boolean) {
    setPending(id); setError('')
    try {
      if (check) await request(path + '/health', { token, method: 'POST', json: { modelId: id } })
      else await request(path, { token, method: 'DELETE', query: { modelId: id } })
      refresh()
    } catch (e) { setError(message(e)) } finally { setPending('') }
  }
  return <section className="mc-root">
    <div className="mc-head"><h1>模型中心</h1><div className="mc-row">
      <button className="button secondary" onClick={() => setLogs(null)}><History size={16}/>调用记录</button>
      <button className="button primary" onClick={() => setEdit(null)}><Plus size={16}/>注册模型</button>
    </div></div>
    <div className="mc-panel">
      <form className="mc-bar" onSubmit={e => {
        e.preventDefault()
        const values = new FormData(e.currentTarget)
        setQuery({ name: String(values.get('name')).trim(), kind: String(values.get('kind')), page: 1 })
      }}>
        <input aria-label="按名称搜索模型" name="name" placeholder="按名称搜索模型" type="search"/>
        <select name="kind" aria-label="模型类型"><option value="">全部类型</option>{typeOptions}</select>
        <button className="button secondary"><Search size={15}/>搜索</button>
        <button type="button" className="icon-button" aria-label="刷新模型" title="刷新模型" onClick={refresh}><RefreshCw className={loading ? 'spin' : ''} size={16}/></button>
      </form>
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="mc-table" aria-busy={loading}><table>
        <thead><tr><th>模型与供应商</th><th>类型</th><th>服务地址</th><th>并发 / 超时</th><th>最近检测</th><th>近 30 天调用 / 费用</th><th>操作</th></tr></thead>
        <tbody>{data?.records.map(item => {
          const { model } = item
          return <tr key={model.id}>
            <td><strong><Cpu size={16} /> {model.name}</strong><small>{model.provider}{model.dimensions ? ' · ' + model.dimensions + ' 维' : ''}</small></td>
            <td>{kinds[model.kind]}</td>
            <td><span className="mc-endpoint">{item.endpoint}</span><small>{item.hasKey ? '已配置密钥' : '无密钥'}</small></td>
            <td>{item.concurrency} / {item.timeoutSeconds} 秒</td>
            <td>{!item.enabled ? '已停用' : pending === model.id ? '处理中…' : item.healthy === null ? '未检测'
              : item.healthy ? <span className="mc-ok"><CheckCircle2 size={14}/> 正常</span> : <span className="mc-fail">检测失败</span>}
              {item.lastCheck && <small>{time(item.lastCheck)}</small>}</td>
            <td><button className="text-button" onClick={() => setLogs(model)}>{item.calls} 次 / {money(item.amount)}</button></td>
            <td><div className="mc-row">
              <button className="text-button" disabled={!!pending || !item.enabled} onClick={() => action(model.id, true)}><Activity size={15}/> 检测</button>
              <button className="icon-button" title="编辑模型" aria-label={'编辑 ' + model.name} disabled={!!pending} onClick={() => setEdit(item)}><Pencil size={15}/></button>
              <button className="icon-button" title="删除模型" aria-label={'删除 ' + model.name} disabled={!!pending} onClick={() => {
                if (window.confirm('确定要删除模型「' + model.name + '」吗？')) void action(model.id, false)
              }}><Trash2 size={15}/></button>
            </div></td>
          </tr>
        })}
        {data?.total === 0 && <tr><td colSpan={7}>{query.kind || query.name ? '没有符合条件的模型' : '尚未注册模型。点击「注册模型」可发现本机 Ollama 已安装的模型。'}</td></tr>}
      </tbody></table></div>
      {data && <div className="mc-foot">共 {data.total} 个模型<Pager data={data} onPage={page => setQuery({ ...query, page })}/></div>}
    </div>
    {edit !== undefined && <ModelForm token={token} item={edit ?? undefined} close={() => setEdit(undefined)} saved={() => {
      setEdit(undefined); refresh()
    }}/>}
    {logs !== undefined && <ModelCalls token={token} model={logs ?? undefined} close={() => setLogs(undefined)}/>}
  </section>
}

const slots = [
  ['chatModelId', 'CHAT', '摘要与问题改写', '内置规则'],
  ['rerankModelId', 'RERANK', '候选切片重排', '本地综合排序'],
  ['visionModelId', 'VISION', '图像理解', '关闭'],
  ['ocrModelId', 'OCR', '文字识别', '使用部署默认值'],
] as const

function SettingsForm({ token, knowledgeBaseId }: { token: string; knowledgeBaseId: string }) {
  const { list, error: choiceError } = useModelChoices(token)
  const can = useCan()
  const [data, setData] = useState<Intelligence>()
  const [error, setError] = useState('')
  const [saved, setSaved] = useState(false)
  const [busy, setBusy] = useState(false)
  useEffect(() => {
    let live = true
    request<Intelligence>('/models/settings', { token, query: { knowledgeBaseId } })
      .then(d => { if (live) setData(d) }).catch(e => { if (live) setError(message(e)) })
    return () => { live = false }
  }, [token, knowledgeBaseId])
  async function save() {
    setBusy(true); setError(''); setSaved(false)
    try {
      const result = await request<Intelligence>('/models/settings', { token, method: 'PUT', json: data })
      setData(result); setSaved(true)
    } catch (e) { setError(message(e)) } finally { setBusy(false) }
  }
  return <form className="mc-settings" onSubmit={e => { e.preventDefault(); void save() }} onChange={() => setSaved(false)}>
    {data && <fieldset disabled={busy}>
      <div className="mc-grid">
        {slots.map(([key, kind, title, fallback]) => {
          const choices = list.filter(c => c.kind === kind)
          const missing = !!data[key] && !choices.some(c => c.id === data[key])
          return <label key={key}>{title}
            <select value={data[key] ?? ''} disabled={(kind === 'OCR' || kind === 'VISION') && !can('document:ocr') && !data[key]}
              onChange={e => setData({ ...data, [key]: e.target.value || null })}>
              <option value="">{kind === 'OCR' && data.visionModelId ? '仅使用图像理解' : fallback}</option>
              {missing && <option value={data[key] ?? ''} disabled>已停用或不可用</option>}
              {choices.map(c => <option value={c.id} key={c.id}>{c.name} · {c.provider}</option>)}
            </select>
          </label>
        })}
      </div>
      <div className="mc-grid">
        <label className="mc-check"><input type="checkbox" checked={data.rewrite} onChange={e => setData({ ...data, rewrite: e.target.checked })}/>改写、扩展和拆解问题</label>
        <label>父片大小<select value={data.parentChildren} onChange={e => setData({ ...data, parentChildren: Number(e.target.value) })}>
          <option value="0">关闭父子切片</option>
          {Array.from({ length: 11 }, (_, i) => <option key={i} value={i+2}>{i+2} 个相邻子片</option>)}
        </select></label>
        <label className="mc-check"><input type="checkbox" checked={data.incremental} onChange={e => setData({ ...data, incremental: e.target.checked })}/>增量复用已有向量</label>
        <label className="mc-check"><input type="checkbox" checked={data.semantic} onChange={e => setData({ ...data, semantic: e.target.checked })}/>语义切片</label>
        {data.semantic && <label>语义切分阈值<input type="number" min="0" max="1" required step="0.01" defaultValue={data.semanticThreshold}
          onChange={e => setData({ ...data, semanticThreshold: Number(e.target.value) })}/></label>}
      </div>
      <p>问题改写和重排会向所选服务发送问题或候选片段。图片处理会发送图像，并消耗识别页数额度。语义切片需额外计算句向量，Excel 保留表格结构。</p>
      <div className="mc-row">
        <button className="button primary" disabled={busy || !!choiceError}>保存智能配置</button>
        {saved && <strong role="status" className="mc-ok">已保存</strong>}
        <span>检索选项立即生效。要让已有文档使用新的切片和图片设置，请重建索引。</span>
      </div>
    </fieldset>}
    {(error || choiceError) && <p className="form-error" role="alert">{error || choiceError}</p>}
  </form>
}

export function LibraryIntelligence({ token, knowledgeBaseId }: { token: string; knowledgeBaseId: string }) {
  const [open, setOpen] = useState(false)
  const can = useCan()
  if (!can('kb:strategy') || !can('kb:update') || !can('kb:list')) return null
  return <details className="mc-panel mc-library" onToggle={event => setOpen(event.currentTarget.open)}>
    <summary><Settings2 size={17}/> 智能检索与索引 <ChevronRight size={17}/></summary>
    {open && <SettingsForm key={knowledgeBaseId} token={token} knowledgeBaseId={knowledgeBaseId}/>}
  </details>
}
