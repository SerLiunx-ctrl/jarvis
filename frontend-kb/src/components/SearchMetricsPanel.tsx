import { useEffect, useState } from 'react'
import { RefreshCw } from 'lucide-react'
import { api } from '../api'
import type { SearchMetricRange, SearchMetricSource, SearchMetricSummary, SearchMetricsResponse } from '../api'
import './SearchMetricsPanel.css'

const POLL_INTERVAL = 30_000
const counts = new Intl.NumberFormat('zh-CN')
const rates = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 1 })
const hourLabels = new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' })
const dayLabels = new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric' })
const measures = {
  requests: { label: '检索量', format: (value: number) => counts.format(value) },
  matchRate: { label: '结果命中率', format: (value: number) => rates.format(value) },
  latencyP95Ms: { label: 'P95 耗时', format: (value: number) => `${counts.format(value)} ms` },
  cacheUseRate: { label: '缓存使用率', format: (value: number) => rates.format(value) },
  recallSuccessRate: { label: '召回成功率', format: (value: number) => rates.format(value) },
}
type Measure = keyof typeof measures

function metricValue(measure: Measure, value: number | null | undefined) {
  return value == null ? '—' : measures[measure].format(value)
}

function latency(value: number | null | undefined) {
  return metricValue('latencyP95Ms', value)
}

function MetricCards({ metrics }: { metrics?: SearchMetricSummary }) {
  const fmt = (value: number | undefined) => value == null ? '—' : counts.format(value)
  return <dl className="search-metrics-cards">
    <div><dt>检索量</dt><dd>{metricValue('requests', metrics?.requests)}</dd>
      <small>{fmt(metrics && metrics.requests - metrics.succeeded)} 次失败</small></div>
    <div><dt>结果命中率</dt><dd>{metricValue('matchRate', metrics?.matchRate)}</dd>
      <small>{fmt(metrics?.matched)} 次有结果 · {fmt(metrics && metrics.succeeded - metrics.matched)} 次空结果</small></div>
    <div><dt>P95 耗时</dt><dd>{latency(metrics?.latencyP95Ms)}</dd>
      <small>P50 {latency(metrics?.latencyP50Ms)}</small></div>
    <div><dt>缓存使用率</dt><dd>{metricValue('cacheUseRate', metrics?.cacheUseRate)}</dd>
      <small>{fmt(metrics?.cacheHits)} / {fmt(metrics?.cacheLookups)} 次命中 · {fmt(metrics?.cacheErrors)} 次异常</small></div>
    <div><dt>召回成功率</dt><dd>{metricValue('recallSuccessRate', metrics?.recallSuccessRate)}</dd>
      <small>{fmt(metrics?.successfulRecalls)} / {fmt(metrics?.recallRequests)} 次实时召回</small></div>
  </dl>
}

function SearchMetricsTrend({ data }: { data: SearchMetricsResponse }) {
  const [measure, setMeasure] = useState<Measure>('requests')
  const [selectedStart, setSelectedStart] = useState<string | null>(null)
  const dates = data.interval === 'hour' ? hourLabels : dayLabels
  const selected = data.trend.find(point => point.start === selectedStart)
  const maximum = measure === 'requests' || measure === 'latencyP95Ms'
    ? Math.max(1, ...data.trend.map(point => point.metrics[measure] ?? 0)) : 1
  const first = data.trend[0]
  const last = data.trend.at(-1)

  return <div className="search-metrics-trend">
    <div className="search-metrics-chart-head">
      <label>趋势指标 <select aria-label="趋势指标" value={measure} onChange={event => setMeasure(event.target.value as Measure)}>
        {Object.entries(measures).map(([key, option]) => <option key={key} value={key}>{option.label}</option>)}
      </select></label>
      <small>缓存命中 P95 <strong>{latency(data.summary.cacheLatencyP95Ms)}</strong> · 实时召回 P95 <strong>{latency(data.summary.recallLatencyP95Ms)}</strong></small>
    </div>
    <div className="search-metrics-chart" role="group" aria-label={`${measures[measure].label}趋势`}>
      {data.trend.map(point => {
        const amount = point.metrics[measure]
        const label = `${dates.format(new Date(point.start))} · ${metricValue(measure, amount)}`
        return <button key={point.start} type="button" aria-label={label} title={label}
          aria-pressed={selected?.start === point.start} onClick={() => setSelectedStart(point.start)}>
          <span data-empty={amount===null} data-zero={amount===0} style={{ height: `${(amount ?? 0) / maximum * 100}%` }} />
        </button>
      })}
    </div>
    <div className="search-metrics-axis">
      <span>{first && dates.format(new Date(first.start))}</span>
      <span aria-live="polite">{selected && `${dates.format(new Date(selected.start))} · ${metricValue(measure, selected.metrics[measure])}`}</span>
      <span>{last && dates.format(new Date(last.start))}</span>
    </div>
  </div>
}

export function SearchMetricsPanel({ token }: { token: string }) {
  const [range, setRange] = useState<SearchMetricRange>('24h')
  const [scope, setScope] = useState('')
  const [source, setSource] = useState<SearchMetricSource | ''>('')
  const [libraries, setLibraries] = useState<{ id: string; name: string }[]>([])
  const [libraryError, setLibraryError] = useState(false)
  const [data, setData] = useState<SearchMetricsResponse | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(true)
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    let active = true
    let page = 1
    async function listLibraries() {
      while (active) {
        const next = await api.listKnowledgeBases(token, { page, size: 100 })
        if (!active) return
        const current = next.records.map(({ id, name }) => ({ id, name }))
        setLibraries(previous => [...previous, ...current.filter(option => !previous.some(item => item.id === option.id))])
        if (next.records.length === 0 || next.page * next.size >= next.total) return
        page = next.page + 1
      }
    }
    setLibraries([])
    setLibraryError(false)
    void listLibraries().catch(() => { if (active) setLibraryError(true) })
    return () => { active = false }
  }, [token])

  useEffect(() => {
    let active = true
    let timer: number | undefined
    async function load() {
      setBusy(true)
      try {
        const response = await api.searchMetrics(token, {
          range, knowledgeBaseId: scope && scope !== 'MULTI' ? scope : undefined,
          multiOnly: scope === 'MULTI' || undefined, source: source || undefined,
        })
        if (active) {
          setData(response)
          setError('')
        }
      } catch (cause) {
        if (active) setError(cause instanceof Error ? cause.message : '暂时无法获取检索性能')
      } finally {
        if (active) {
          setBusy(false)
          timer = window.setTimeout(load, POLL_INTERVAL)
        }
      }
    }
    void load()
    return () => { active = false; window.clearTimeout(timer) }
  }, [token, range, scope, source, revision])

  return <section className="search-metrics" aria-labelledby="search-metrics-title" aria-busy={busy}>
    <header className="search-metrics-header">
      <h2 id="search-metrics-title">检索性能</h2>
      <div className="search-metrics-filters">
        <label>时间<select aria-label="时间" value={range} onChange={event => { setData(null); setRange(event.target.value as SearchMetricRange) }}>
          <option value="24h">最近 24 小时</option><option value="7d">最近 7 天</option><option value="30d">最近 30 天</option>
        </select></label>
        <label>范围<select aria-label="范围" value={scope} onChange={event => { setData(null); setScope(event.target.value) }}>
          <option value="">全部请求</option><option value="MULTI">多库检索</option>
          {libraries.map(library => <option key={library.id} value={library.id}>{library.name} · 单库</option>)}
        </select></label>
        <label>来源<select aria-label="来源" value={source} onChange={event => { setData(null); setSource(event.target.value as SearchMetricSource | '') }}>
          <option value="">全部来源</option><option value="PLATFORM">平台</option><option value="OPEN_API">开放接口</option>
        </select></label>
        <button type="button" className="icon-button panel-action" aria-label="刷新检索性能" title="刷新检索性能"
          disabled={busy} onClick={() => setRevision(value => value + 1)}><RefreshCw size={15} /></button>
      </div>
    </header>
    {libraryError && <p className="search-metrics-message">暂时无法加载完整的知识库筛选列表。</p>}
    {error && <p className="search-metrics-message" role="alert">{error}</p>}
    <MetricCards metrics={data?.summary} />
    {data && data.summary.requests > 0 ? <SearchMetricsTrend data={data} />
      : data && <p className="search-metrics-message" role="status">所选范围内暂无检索数据</p>}
    {data && <footer className="search-metrics-footer"><time dateTime={data.to}>更新于 {hourLabels.format(new Date(data.to))}</time></footer>}
  </section>
}
