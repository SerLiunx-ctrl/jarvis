import { useEffect, useState } from 'react'
import { Play, Plus, Save, Trash2 } from 'lucide-react'
import { type PageResult } from '../api'
import { useCan } from '../access'
import { LibraryPicker, modes, Pager, reason, StrategyFields, TargetPicker } from './SearchControls'
import { searchApi, type SearchPageProps, type Dataset, type Sample, type Plan, type Report } from './searchApi'

const emptySample = (): Sample => ({ question: '', documentIds: [], chunkIds: [] })
const emptySet = (): Dataset => ({ name: '', samples: [emptySample()] })
const percentage = (n: number) => (100 * n).toFixed(1) + '%'

export function SearchEvaluation({ token, initialKnowledgeBaseId, onOpenDocument }: SearchPageProps) {
  const can = useCan()
  const [page, setPage] = useState(1)
  const [revision, refresh] = useState(0)
  const [data, setData] = useState<PageResult<Dataset>>()
  const [draft, setDraft] = useState<Dataset>(emptySet)
  const [tab, setTab] = useState<'edit' | 'run' | 'history'>('edit')
  const [plans, setPlans] = useState<Plan[]>([{ name: '方案 A', knowledgeBaseIds: initialKnowledgeBaseId ? [initialKnowledgeBaseId] : [], strategy: {} }])
  const [history, setHistory] = useState<PageResult<Report>>()
  const [historyPage, setHistoryPage] = useState(1)
  const [busy, setBusy] = useState(false)
  const [dirty, setDirty] = useState(false)
  const [error, setError] = useState('')
  const id = draft.evaluationId

  useEffect(() => {
    let active = true
    void searchApi.datasets(token, page).then(result => { if (active) setData(result) })
      .catch(err => { if (active) setError(reason(err)) })
    return () => { active = false }
  }, [token, page, revision])

  useEffect(() => {
    if (!id || tab !== 'history') return
    let active = true
    setHistory(undefined)
    void searchApi.history(token, id, historyPage).then(result => { if (active) setHistory(result) })
      .catch(err => { if (active) setError(reason(err)) })
    return () => { active = false }
  }, [token, id, tab, historyPage, revision])

  function select(next: Dataset) {
    if (dirty && !window.confirm('当前评测集尚未保存，放弃修改并切换？')) return
    setDraft(next)
    setDirty(false)
    setTab(next.evaluationId ? 'run' : 'edit')
    setError('')
    setHistoryPage(1)
    setHistory(undefined)
  }

  async function perform(action: () => Promise<void>) {
    setBusy(true)
    setError('')
    try { await action() } catch (err) { setError(reason(err)) }
    finally { setBusy(false) }
  }
  async function save() {
    const saved = await searchApi.save(token, draft)
    setDraft(saved)
    setDirty(false)
    setTab('run')
    setPage(1)
    refresh(n => n + 1)
  }
  async function remove() {
    if (!id || !window.confirm('删除此评测集及其所有运行报告？')) return
    await searchApi.remove(token, id)
    setDraft(emptySet())
    setDirty(false)
    setTab('edit')
    setPage(1)
    refresh(n => n + 1)
  }
  async function run() {
    if (!id) return
    if (plans.some(p => !p.knowledgeBaseIds.length)) throw new Error('每组方案至少选择一个知识库。')
    const report = await searchApi.run(token, id, plans)
    setHistory({ records: [report], page: 1, size: 1, total: 1 })
    setHistoryPage(1)
    setTab('history')
  }
  function updatePlan(i: number, patch: Partial<Plan>) {
    setPlans(current => current.map((plan, index) => index === i ? { ...plan, ...patch } : plan))
  }

  return <section className="sl-layout" aria-label="检索评测">
    <aside className="sl-card">
      <div className="sl-spread"><h2>评测集</h2><button className="text-button" disabled={busy} onClick={() => select(emptySet())}>
        <Plus size={15}/>新建
      </button></div>
      {data?.records.map(item => <button className="sl-text" key={item.evaluationId} disabled={busy}
        aria-pressed={id === item.evaluationId} onClick={() => select(item)}>
        {item.name} <small>· {item.samples.length} 题</small>
      </button>)}
      {data && !data.records.length && <p className="sl-muted">先添加问题和预期来源，再比较不同知识库或检索策略。</p>}
      <Pager data={data} onPage={setPage}/>
    </aside>
    <div className="sl-stack">
      <div className="sl-card">
        <div className="sl-spread"><h2>{draft.name || '新建评测集'} {dirty && <small> · 未保存</small>}</h2>
          {id && <button disabled={busy} type="button" className="text-button" onClick={() => void perform(remove)}>
            <Trash2 size={14}/>删除评测集</button>}</div>
        <div className="sl-segments">
          <button disabled={busy} aria-pressed={tab === 'edit'} onClick={() => setTab('edit')}>问题与预期</button>
          {can('kb:search') && <button disabled={!id || busy || dirty} aria-pressed={tab === 'run'} onClick={() => setTab('run')}>方案对比</button>}
          <button disabled={!id || busy || dirty} aria-pressed={tab === 'history'} onClick={() => setTab('history')}>评测报告</button>
        </div>
        {error && <p role="alert">{error}</p>}
      </div>
      {tab === 'edit' && <form onSubmit={e => { e.preventDefault(); void perform(save) }}>
        <fieldset className="sl-card" disabled={busy} style={{ margin: 0 }}>
          <DatasetEditor key={id || 'new'} token={token} value={draft} initialId={initialKnowledgeBaseId}
            onChange={next => { setDraft(next); setDirty(true) }}/>
          <div className="sl-spread"><small>每题至少选择一个预期文档或切片。</small>
            <button className="button primary" type="submit"><Save size={15}/>保存评测集</button></div>
        </fieldset>
      </form>}
      {can('kb:search') && tab === 'run' && <form className="sl-stack" onSubmit={e => { e.preventDefault(); void perform(run) }}>
        {plans.map((plan, i) => <fieldset className="sl-card" disabled={busy} key={i} style={{ margin: 0 }}>
          <div className="sl-spread">
            <label>方案名称<input required value={plan.name} maxLength={100}
              onChange={e => updatePlan(i, { name: e.target.value })}/></label>
            {plans.length > 1 && <button type="button" className="text-button"
              onClick={() => setPlans(plans.filter((_, index) => i !== index))}>移除方案</button>}
          </div>
          <LibraryPicker token={token} value={plan.knowledgeBaseIds} onChange={ids => updatePlan(i, { knowledgeBaseIds: ids })}/>
          <StrategyFields value={plan.strategy} onChange={strategy => updatePlan(i, { strategy })}/>
        </fieldset>)}
        <div className="sl-card">
          <small>每组检索同样的 {draft.samples.length} 道题。运行时跳过缓存，评测请求不计入工作台统计。</small>
          <div className="sl-spread">
            <button type="button" className="button secondary" disabled={busy || plans.length >= 4}
              onClick={() => setPlans([...plans, { ...plans[0], name: '方案 ' + 'ABCD'[plans.length] }])}>
              <Plus size={15}/>添加对比方案</button>
            <button className="button primary" type="submit" disabled={busy}><Play size={15}/>{busy ? '正在逐题评测…' : '运行评测'}</button>
          </div>
        </div>
      </form>}
      {tab === 'history' && <div className="sl-card">
        <div className="sl-spread"><h3>历史报告 · 最新优先</h3><Pager data={history} onPage={setHistoryPage}/></div>
        {history?.records[0] ? <ReportView report={history.records[0]} onOpenDocument={onOpenDocument}/>
          : <p className="sl-muted">{history ? '尚未运行评测。' : error ? '报告读取失败。' : '正在读取…'}</p>}
      </div>}
    </div>
  </section>
}

function DatasetEditor({ token, value, initialId, onChange }: {
  token: string; value: Dataset; initialId?: string; onChange: (dataset: Dataset) => void
}) {
  const [ids, setIds] = useState(initialId ? [initialId] : [])
  const [current, setCurrent] = useState(0)
  const index = Math.min(current, value.samples.length - 1)
  const sample = value.samples[index]
  function update(changes: Partial<Sample>) {
    onChange({ ...value, samples: value.samples.map((item, i) => index === i ? { ...item, ...changes } : item) })
  }
  return <>
    <label>评测集名称<input placeholder="例如，运维手册常见问题" required value={value.name} maxLength={100}
      onChange={e => onChange({ ...value, name: e.target.value })}/></label>
    <div className="sl-row">
      {value.samples.map((item, i) => <button className="sl-chip" type="button" key={i} title={item.question}
        aria-pressed={index === i} onClick={() => setCurrent(i)}>
        第 {i + 1} 题{(!item.question.trim() || !(item.chunkIds.length + item.documentIds.length)) && ' · 待填'}
      </button>)}
      <button className="text-button" type="button" disabled={value.samples.length >= 100}
        onClick={() => { onChange({ ...value, samples: [...value.samples, emptySample()] }); setCurrent(value.samples.length) }}>
        <Plus size={15}/>添加问题</button>
      {value.samples.length > 1 && <button className="text-button" type="button"
        onClick={() => { onChange({ ...value, samples: value.samples.filter((_, i) => i !== index) }); setCurrent(Math.max(0, index - 1)) }}>移除此题</button>}
    </div>
    <label>检索问题<textarea required rows={2} value={sample.question}
      onChange={e => update({ question: e.target.value })}/></label>
    <h3>预期来源</h3>
    <LibraryPicker token={token} value={ids} onChange={setIds} single/>
    <TargetPicker token={token} ids={ids} docs={sample.documentIds} chunks={sample.chunkIds}
      onChange={(documentIds, chunkIds) => update({ documentIds, chunkIds })}/>
  </>
}

function ReportView({ report, onOpenDocument }: { report: Report; onOpenDocument: SearchPageProps['onOpenDocument'] }) {
  return <>
    <small>{new Date(report.createdAt).toLocaleString()} · 每组 {report.results[0].outcomes.length} 题</small>
    <div className="sl-table"><table>
      <thead><tr><th>方案</th><th>Hit@K</th><th>Recall@K</th><th>MRR</th><th>平均耗时</th><th>P95</th></tr></thead>
      <tbody>{report.results.map((r, i) => <tr key={i}>
        <td data-title="方案">{r.plan.name}</td><td data-title="Hit@K">{percentage(r.hitAtK)}</td>
        <td data-title="Recall@K">{percentage(r.recallAtK)}</td>
        <td data-title="MRR">{r.mrr.toFixed(3)}</td><td data-title="平均耗时">{r.averageMs.toFixed(1)} ms</td>
        <td data-title="P95">{r.p95Ms} ms</td>
      </tr>)}</tbody>
    </table></div>
    <small>Hit@K 为至少命中一次的题目比例。Recall@K 为各题召回率的平均值。MRR 为首个正确名次倒数的平均值，未命中计零。</small>
    {report.results.map((r, i) => <details key={i}>
      <summary>{r.plan.name} · {r.settings.map(s => (s.strategy.mode ? modes[s.strategy.mode] : '') + ' Top ' + s.strategy.topK).join('、')}</summary>
      {r.outcomes.map((item, index) => <div key={index} className="sl-note">
        <strong>{index + 1}. {item.question}</strong>
        <p className="sl-muted">{item.firstRank ? '首个命中 #' + item.firstRank : '未命中'} · 召回率 {percentage(item.recall)} · {item.elapsedMs} ms</p>
        {item.hits.map((hit, rank) => <button className="sl-text" disabled={!onOpenDocument} key={hit.chunkId} aria-pressed={hit.expected}
          onClick={() => onOpenDocument?.(hit.knowledgeBaseId, hit.documentId, hit.chunkIndex)}>
          #{rank + 1} {hit.fileName} · 切片 {hit.chunkIndex + 1} {hit.expected && '✓'}
        </button>)}
      </div>)}
    </details>)}
  </>
}
