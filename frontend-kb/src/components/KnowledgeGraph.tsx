import { useEffect, useRef, useState } from 'react'
import { ArrowUpRight, Network, Search } from 'lucide-react'
import { LibraryPicker, reason } from './SearchControls'
import { searchApi, type Graph, type SearchPageProps } from './searchApi'

export function KnowledgeGraph({ token, initialKnowledgeBaseId, onOpenDocument }: SearchPageProps) {
  const [ids, setIds] = useState(initialKnowledgeBaseId ? [initialKnowledgeBaseId] : [])
  const [input, setInput] = useState('')
  const [term, setTerm] = useState('')
  const [version, refresh] = useState(0)
  const [graph, setGraph] = useState<Graph>()
  const [focus, setFocus] = useState('')
  const [other, setOther] = useState('')
  const [error, setError] = useState('')
  const id = initialKnowledgeBaseId || ids[0]
  useEffect(() => {
    if (!id) return
    let live = true
    setGraph(undefined)
    setError('')
    setOther('')
    void searchApi.graph(token, id, term).then(result => {
      if (!live) return
      setGraph(result)
      setFocus(result.nodes[0]?.term || '')
    }).catch(err => { if (live) setError(reason(err)) })
    return () => { live = false }
  }, [id, term, token, version])

  function query(value: string) {
    setInput(value)
    setTerm(value.trim())
    refresh(n => n + 1)
  }
  function choose(value: string) {
    setFocus(value)
    setOther('')
  }
  const node = graph?.nodes.find(item => item.term === focus)
  const linked = graph?.edges.filter(edge => edge.source === focus || edge.target === focus)
    .map(edge => ({ ...edge, term: edge.source === focus ? edge.target : edge.source })) || []
  const selected = linked.find(edge => edge.term === other) || node
  return <section className="sl-layout" aria-label="知识图谱">
    <aside className="sl-stack">
      {!initialKnowledgeBaseId && <div className="sl-card"><LibraryPicker token={token} value={ids} onChange={setIds} single/></div>}
      <form className="sl-card" onSubmit={e => { e.preventDefault(); query(input) }}>
        <label>中心词<input type="search" placeholder="如 Redis 或部署" value={input} maxLength={80}
          onChange={e => setInput(e.target.value)}/></label>
        <div className="sl-spread"><button type="button" className="text-button" onClick={() => query('')}>查看全库</button>
          <button className="button primary" disabled={!id}><Search size={15}/>查询图谱</button></div>
        <small>统计同一切片中共同出现的技术词和中文短语。连线粗细表示共现频次，不能据此推断因果关系。</small>
      </form>
      {!!graph?.nodes.length && <div className="sl-card"><h3>词条与切片数</h3>
        <div className="sl-row">{graph.nodes.map(item =>
          <button className="sl-chip" key={item.term} aria-pressed={focus === item.term} onClick={() => choose(item.term)}>
            {item.term} · {item.count}
          </button>)}</div>
      </div>}
    </aside>
    <div className="sl-stack">
      <section className="sl-card">
        <div className="sl-spread"><h2><Network size={18}/> {term ? '包含“' + term + '”的切片' : '词条共现'}</h2>
          {graph && <small>{graph.nodes.length} 个词条 · {graph.edges.length} 条关系 · {graph.scanned} 个切片</small>}</div>
        {error ? <p role="alert">{error}</p> : !id ? <p>请先选择知识库。</p> : !graph ? <p role="status">正在分析切片…</p>
          : graph.nodes.length ? <>
            <GraphView graph={graph} focus={focus} onFocus={choose}/>
            <small>{graph.truncated ? '只展示最近发布的 500 个匹配切片。' : ''}选择词条可查看相关原文，选择共现项可查看两者共同出现的切片。</small>
          </> : <p>未找到可分析的切片，请调整中心词或检查文档索引。</p>}
      </section>
      {node && selected && <section className="sl-card">
        <div className="sl-spread"><h2>{focus}{other && ' × ' + other} · {selected.count} 个切片</h2>
          <button className="text-button" onClick={() => query(focus)}>以此词重新查询</button></div>
        {!!linked.length && <div className="sl-row"><strong>共现项</strong>
          {linked.map(edge => <button key={edge.term} className="sl-chip" aria-pressed={other === edge.term}
            onClick={() => setOther(other === edge.term ? '' : edge.term)}>{edge.term} · {edge.count}</button>)}</div>}
        {selected.sources.map(source => <article key={source.chunkId} className="sl-note">
          <div className="sl-spread">
            <strong>{source.fileName} · 切片 {source.chunkIndex + 1}</strong>
            {onOpenDocument && <button className="text-button" onClick={() => onOpenDocument(id, source.documentId, source.chunkIndex)}>
              原文定位<ArrowUpRight size={14}/></button>}
          </div>
          {source.headingPath && <small>{source.headingPath}</small>}
          <p>{source.excerpt}</p>
        </article>)}
      </section>}
    </div>
  </section>
}

function GraphView({ graph, focus, onFocus }: { graph: Graph; focus: string; onFocus: (term: string) => void }) {
  const panel = useRef<HTMLDivElement>(null)
  const [compact, setCompact] = useState(false)
  useEffect(() => {
    const observer = new ResizeObserver(([entry]) => setCompact(entry.contentRect.width < 530))
    if (panel.current) observer.observe(panel.current)
    return () => observer.disconnect()
  }, [])
  const ordered = [...graph.nodes].sort((a, b) => Number(b.term === focus) - Number(a.term === focus))
  const rows = Math.ceil((ordered.length - 1) / 2)
  const height = compact ? Math.max(164, rows * 41 + 12) : 504
  const positions = new Map(ordered.map((node, index) => {
    if (compact) {
      const left = index % 2 === 1
      const count = left ? rows : Math.floor((ordered.length - 1) / 2)
      const y = index === 0 ? height / 2 : height * (Math.floor((index - 1) / 2) + 0.5) / count
      const x = index === 0 ? 168 : left ? 53 : 283
      return [node.term, { x, y }] as const
    }
    const angle = (index - 1) / Math.max(1, ordered.length - 1) * Math.PI * 2
    const x = 350 + (index ? 249 * Math.cos(angle) : 0)
    const y = 252 + (index ? 209 * Math.sin(angle) : 0)
    return [node.term, { x, y }] as const
  }))
  return <div ref={panel} className="sl-graph"><svg viewBox={'0 0 ' + (compact ? 336 : 700) + ' ' + height} role="group" aria-label="实体共现图">
    {graph.edges.map(edge => {
      const a = positions.get(edge.source)!
      const b = positions.get(edge.target)!
      const active = focus === edge.source || focus === edge.target
      if (compact && !active) return null
      return <line key={edge.source + ':' + edge.target} x1={a.x} y1={a.y} x2={b.x} y2={b.y}
        stroke={active ? 'var(--primary)' : 'var(--line-strong)'} opacity={active ? 0.65 : 0.38}
        strokeWidth={active ? Math.min(6, Math.sqrt(edge.count) + 0.5) : 1}/>
    })}
    {ordered.map(node => {
      const { x, y } = positions.get(node.term)!
      const label = Array.from(node.term)
      const limit = /^[a-z0-9_.-]+$/i.test(node.term) ? 10 : compact ? 6 : 5
      return <g key={node.term} transform={'translate(' + x + ',' + y + ')'} role="button" tabIndex={0}
        aria-pressed={node.term === focus} aria-label={node.term} onClick={() => onFocus(node.term)}
        onKeyDown={e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onFocus(node.term) } }}>
        <title>{node.term} · {node.count} 个切片</title>
        <rect x={compact ? -46 : -39} y={-15} width={compact ? 92 : 78} height={30} rx={8}/>
        <text textAnchor="middle" dominantBaseline="central">{label.length > limit ? label.slice(0, limit - 1).join('') + '…' : node.term}</text>
      </g>
    })}
  </svg></div>
}
