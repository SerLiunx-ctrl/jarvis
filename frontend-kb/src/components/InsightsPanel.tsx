import { useState } from 'react'
import { Activity, ArrowLeft, ArrowRight, FileSearch, Link2Off, Network, RefreshCw, Search } from 'lucide-react'
import { message, useCan, useResource } from '../access'
import { request, type PageResult } from '../api'
import { InsightPager, type Scope } from './InsightPager'
import { StructuredTable } from './StructuredTable'
import './InsightsPanel.css'

type Origin = {
  documentId: string; revision: string; fileName: string; chunkId: string; chunkIndex: number
  pageNumber?: number; sheetName?: string; cellRange?: string; quote: string
}
type Issue = { kind: string; reason: string; similarity: number | null; first: Origin; second: Origin }
type Health = {
  metrics: Record<string, number>; coverage: number | null; scanned: number; truncated: boolean
  duplicatePairs: number; conflicts: number; issues: PageResult<Issue>
}
type Relation = { source: string; predicate: string; target: string; mentions: number; evidence: Origin }
type Graph = {
  scanned: number; truncated: boolean; entityCount: number; relationCount: number; seeds: string[]
  paths: PageResult<{ entities: string[]; relations: Relation[] }>
}
const endpoint = '/knowledge-bases/insights/'

type InsightScope = Scope & {
  onChanged?: () => void
  onOpenDocument?: (kb: string, id: string, index?: number) => void
}

export function InsightsPanel({ tab, ...scope }: InsightScope & { tab: 'table' | 'graph' | 'health' }) {
  const can = useCan()
  const allowed = can('document:read') && can('kb:' + tab) && (tab !== 'table' || can('kb:search'))
  return (
    <section key={scope.knowledgeBaseId} className="insights-panel">
      {!allowed ? <p role="alert">当前账号缺少文档读取或对应的分析权限。</p> :
        tab === 'table' ? <StructuredTable {...scope} /> :
        tab === 'graph' ? <EvidenceGraph {...scope} /> : <LibraryHealth {...scope} />}
    </section>
  )
}

function Evidence({ source, onOpen }: { source: Origin; onOpen?: () => void }) {
  return (
    <div className="insight-evidence">
      <span><FileSearch size={15} />{source.fileName}</span>
      <blockquote>{source.quote}</blockquote>
      <small title={source.chunkId}>切片 #{source.chunkIndex + 1}
        {source.pageNumber && ' · 第 ' + source.pageNumber + ' 页'}
        {source.sheetName && ' · ' + source.sheetName + ' · ' + source.cellRange}
      </small>
      {onOpen && <button type="button" className="insight-open" onClick={onOpen}>查看来源</button>}
    </div>
  )
}

function AnalysisRange({ data }: { data: Graph | Health }) {
  return <small>已分析 {data.scanned} 个有效切片{data.truncated && ' · 已达到分析上限，线索仅覆盖部分数据'}</small>
}

function LibraryHealth({ token, knowledgeBaseId, onChanged, onOpenDocument }: InsightScope) {
  const [kind, setKind] = useState('all')
  const [page, setPage] = useState(1)
  const { data, loading, error, refresh } = useResource<Health>(token, endpoint + 'health', { knowledgeBaseId, kind, page, size: 10 })
  const [action, setAction] = useState('')
  const [busy, setBusy] = useState(false)
  const can = useCan()

  async function remove(keep: Origin, drop: Origin) {
    if (!window.confirm(`确定解除「${drop.fileName}」在此库的引用？\n保留「${keep.fileName}」。解除后将清理被移除文档的索引与切片，原文件仍在“所有文档”中。`)) return
    setBusy(true)
    setAction('')
    try {
      await request(endpoint + 'deduplicate', { token, method: 'POST', json: {
        knowledgeBaseId, keepDocumentId: keep.documentId, keepRevision: keep.revision, keepChunkId: keep.chunkId,
        removeDocumentId: drop.documentId, removeRevision: drop.revision, removeChunkId: drop.chunkId,
      } })
      setAction('已解除重复引用，保留原文件。')
      onChanged?.()
      setPage(1)
      refresh()
    } catch (err) { setAction(message(err)) } finally { setBusy(false) }
  }

  return (
    <>
      <header className="insight-heading">
        <h3><Activity size={18} />知识健康度</h3>
        <button type="button" className="button secondary" disabled={loading || busy} onClick={refresh}><RefreshCw size={15}/>刷新</button>
      </header>
      {error && <p role="alert">{error}</p>}
      {action && <p role="status">{action}</p>}
      {data && !error && <>
        <dl className="insight-stats">
          <div><dt>检索覆盖率</dt><dd>{data.coverage == null ? '—' : data.coverage.toFixed(1) + '%'}</dd>
            <small>可检索 {data.metrics.searchable} / {data.metrics.documents} 份</small></div>
          <div><dt>有效切片</dt><dd>{data.metrics.chunks}</dd><small>少于 20 字 {data.metrics.shortChunks} 个</small></div>
          <div><dt>索引失败</dt><dd>{data.metrics.failed}</dd><small>处理中 {data.metrics.processing} 份</small></div>
          <div><dt>已过期</dt><dd>{data.metrics.expired}</dd><small>未生效 {data.metrics.future} 份</small></div>
        </dl>
        <div className="insight-inline">
          <div className="insight-switch">
            {[['all','全部线索'], ['duplicate', '正文重复 ' + data.duplicatePairs], ['conflict', '潜在冲突 ' + data.conflicts]].map(([value, label]) =>
              <button key={value} type="button" aria-pressed={kind === value} disabled={loading || busy}
                onClick={() => { setKind(value); setPage(1) }}>{label}</button>)}
          </div>
          <AnalysisRange data={data}/>
        </div>
        <small>冲突来自规则提取的数值或肯否陈述，可能涉及不同条件。相似度根据三字片段重合率计算，请核对原文后再处理。</small>
        {!loading && !data.issues.records.length && <p className="insight-empty">本次分析未发现匹配的线索。</p>}
        {!loading && data.issues.records.map((issue, i) =>
          <article className="insight-card" key={i}>
            <header><strong>{issue.kind}{issue.similarity != null && ' · ' + (issue.similarity * 100).toFixed(1) + '%'}</strong>{issue.reason}</header>
            <div className="insight-comparison">
              {[issue.first, issue.second].map((source, index) => <div key={source.chunkId}>
                <Evidence source={source} onOpen={onOpenDocument && can('chunk:read') ?
                  () => onOpenDocument(knowledgeBaseId, source.documentId, source.chunkIndex) : undefined}/>
                {issue.similarity != null && can('document:delete') && <button type="button" className="button secondary"
                  disabled={busy} onClick={() => void remove(index === 0 ? issue.second : issue.first, source)}>
                  <Link2Off size={14}/>解除这份引用
                </button>}
              </div>)}
            </div>
          </article>)}
        <InsightPager data={data.issues} busy={loading || busy} onPage={setPage}/>
      </>}
      {loading && <p role="status">正在分析知识库…</p>}
    </>
  )
}

function EvidenceGraph({ token, knowledgeBaseId, onOpenDocument }: InsightScope) {
  const can = useCan()
  const [question, setQuestion] = useState('')
  const [hops, setHops] = useState(2)
  const [page, setPage] = useState(1)
  const [result, setResult] = useState<Graph>()
  const [last, setLast] = useState({ question: '', hops: 2 })
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function search(term: string, depth: number, next = 1) {
    setBusy(true)
    setError('')
    try {
      const data = await request<Graph>(endpoint + 'graph', { token, query: {
        knowledgeBaseId, question: term, hops: depth, page: next, size: 10,
      } })
      setResult(data)
      setLast({ question: term, hops: depth })
      setPage(next)
    } catch (err) { setError(message(err)); setResult(undefined) } finally { setBusy(false) }
  }

  return <>
    <header className="insight-heading"><h3><Network size={18}/>多跳关系检索</h3></header>
    <p>输入实体或问题，从有效切片的明确陈述中查找关联路径。留空可浏览高频实体，每次检索消耗一次检索额度。</p>
    <form className="insight-inline" onSubmit={e => { e.preventDefault(); void search(question.trim(), hops) }}>
      <input className="insight-grow" aria-label="实体或问题" placeholder="例如，订单服务依赖哪些组件？" maxLength={500}
        value={question} onChange={e => setQuestion(e.target.value)}/>
      <label>深度<select value={hops} onChange={e => setHops(+e.target.value)}>
        {[1,2,3].map(h => <option key={h} value={h}>{h} 跳</option>)}
      </select></label>
      <button className="button primary" disabled={busy}><Search size={16}/>查找关系</button>
    </form>
    {error && <p role="alert">{error}</p>}
    {busy && <p role="status">正在查找关系…</p>}
    {result && !busy && <>
      <div className="insight-inline">
        <strong>{result.entityCount} 个实体 · {result.relationCount} 条关系</strong>
        <AnalysisRange data={result}/>
      </div>
      {!!result.seeds.length && <p>起点 · {result.seeds.join('、')}</p>}
      {!result.paths.total && <p className="insight-empty">未找到关系。可换用原文中的实体名称，或留空浏览。</p>}
      {result.paths.records.map(({ relations, entities }, i) =>
        <details className="insight-card" key={page + '-' + i} open={i === 0}>
          <summary><span className="insight-chain">
            <strong>{entities[0]}</strong>
            {relations.map((relation, j) => <span key={j}>
              <span className="insight-arrow">{relation.predicate}
                {relation.source === entities[j] ? <ArrowRight size={18}/> : <ArrowLeft size={18}/>}
              </span>
              <strong>{entities[j+1]}</strong>
            </span>)}
          </span></summary>
          {relations.map((r,j) => <div key={j}>
            <p>{r.source} {r.predicate} {r.target} · 提及 {r.mentions} 次</p>
            <Evidence source={r.evidence} onOpen={onOpenDocument && can('chunk:read') ?
              () => onOpenDocument(knowledgeBaseId, r.evidence.documentId, r.evidence.chunkIndex) : undefined}/>
          </div>)}
        </details>)}
      <InsightPager data={result.paths} busy={busy} onPage={next => void search(last.question, last.hops, next)}/>
    </>}
  </>
}
