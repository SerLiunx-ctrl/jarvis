import { useEffect, useRef, useState } from 'react'
import { ChevronLeft, ChevronRight, ListFilter, MapPin, X } from 'lucide-react'
import { request, type PageResult } from '../api'

const comparisons = {
  CONTAINS: '包含', EQUALS: '显示值等于', GT: '大于', GTE: '大于等于', LT: '小于', LTE: '小于等于',
  DATE_FROM: '日期起（含）', DATE_TO: '日期止（含）', DATE_EQUALS: '日期等于', EMPTY: '为空', NOT_EMPTY: '有值',
}
type Filter = { column: string; operator: keyof typeof comparisons; value: string }
type Criteria = { columns?: string[]; filters?: Filter[]; sumColumn?: string }
type Query = Criteria & { page?: number; sheetName?: string; locateRow?: number }
type Sheet = {
  sheets: string[]; sheetName: string; columns: string[]; availableColumns: Record<string, string>
  rows: PageResult<{ number: number; cells: string[] }>; numericCount: number; sum: string | null
}

function columnNumber(column: string) {
  return Array.from(column).reduce((n, c) => 26 * n + c.charCodeAt(0) - 64, 0)
}

function address(range: string) {
  const match = /^([A-Z]+)(\d+)(?::([A-Z]+)(\d+))?$/.exec(range.toUpperCase())
  if (!match) return
  const [, a, b, c, d] = match
  const start = columnNumber(a)
  const end = c ? columnNumber(c) : start
  const top = Number(b)
  const bottom = d ? Number(d) : top
  if (start > end || end > 16384 || top < 1 || top > bottom || bottom > 1048576) return
  return { top, bottom, start, end }
}

export function SpreadsheetPreview({ token, fileId, sheetName, cellRange, version }: {
  token: string; fileId: string; version?: number; sheetName?: string | null; cellRange?: string | null
}) {
  const [query, setQuery] = useState<Query>({ sheetName: sheetName ?? undefined, locateRow: address(cellRange ?? '')?.top })
  const [sheet, setSheet] = useState<Sheet>()
  const [draft, setDraft] = useState<Criteria>({})
  const [target, setTarget] = useState(cellRange || '')
  const [range, setRange] = useState(target)
  const [editing, setEditing] = useState(false)
  const [pending, setPending] = useState(true)
  const [error, setError] = useState('')
  const grid = useRef<HTMLDivElement>(null)
  const selected = address(range)

  useEffect(() => {
    let current = true
    setPending(true)
    setError('')
    request<Sheet>('/files/preview/spreadsheet', { token, method: 'POST', query:{ version }, json: { fileId, ...query } })
      .then(value => {
        if (!current) return
        // 从超宽表格命中第 64 列之后的范围时，窗口跟随定位列。
        const focus = address(range)
        if (query.locateRow && focus && !value.columns.some(c => columnNumber(c) >= focus.start && columnNumber(c) <= focus.end)) {
          const keys = Object.keys(value.availableColumns)
          const index = keys.findIndex(c => columnNumber(c) >= focus.start && columnNumber(c) <= focus.end)
          if (index >= 0) {
            setQuery({ ...query, columns: keys.slice(index, index + 64) })
            return
          }
        }
        setSheet(value)
        setDraft({ filters: query.filters, columns: value.columns, sumColumn: query.sumColumn })
        setPending(false)
      }).catch(e => { if (current) { setPending(false); setError(e.message || '表格读取失败') } })
    return () => { current = false }
  }, [token, fileId, query, range, version])

  useEffect(() => {
    const cell = grid.current?.querySelector('.pv-selected')
    if (cell) cell.scrollIntoView({ block: 'center', inline: 'center' })
    else grid.current?.scrollTo(0, 0)
  }, [sheet])

  function locate(text: string) {
    const next = address(text)
    if (!next) { setError('请使用 A1 或 A1:D8 这样的单元格地址'); return }
    setRange(text)
    setTarget(text)
    setEditing(false)
    setQuery({ sheetName: sheet?.sheetName, locateRow: next.top })
  }

  function reset(name?: string) {
    setTarget('')
    setRange('')
    setQuery({ sheetName: name })
    setEditing(false)
  }

  function patchFilter(index: number, patch: Partial<Filter>) {
    setDraft({ ...draft, filters: draft.filters?.map((f, i) => index === i ? { ...f, ...patch } : f) })
  }

  if (!sheet) return error ? <p className="form-error" role="alert">{error} <button className="button secondary"
    onClick={() => reset()}>打开首张表</button></p> : <p className="pv-loading">正在读取工作表…</p>

  const { availableColumns, columns, rows } = sheet
  const keys = Object.keys(availableColumns)
  const options = keys.map(c => <option key={c} value={c}>{c}　{availableColumns[c]}</option>)
  const navigate = (page: number) => setQuery({ ...query, page, locateRow: undefined })
  return <section className="pv-sheet" aria-busy={pending}>
    <div className="pv-bar">
      <select aria-label="工作表" value={sheet.sheetName} onChange={e => reset(e.target.value)}>
        {sheet.sheets.map(name => <option key={name}>{name}</option>)}
      </select>
      <form className="pv-tools" onSubmit={e => { e.preventDefault(); locate(target) }}>
        <input placeholder="A1:D8" aria-label="单元格地址" value={target} maxLength={22} onChange={e => setTarget(e.target.value.toUpperCase())}/>
        <button className="icon-button" aria-label="定位原文并清除筛选" title="定位原文并清除筛选"><MapPin size={17}/></button>
      </form>
      <button className="button secondary" disabled={!keys.length || pending} aria-expanded={editing}
        onClick={() => setEditing(!editing)}><ListFilter size={16}/>筛选、选列与统计</button>
      {(query.filters?.length || query.columns || query.sumColumn || error) && <button className="button secondary"
        onClick={() => reset(sheet.sheetName)}>重置</button>}
    </div>
    {error && <p className="form-error" role="alert">{error}</p>}
    {editing && <form className="pv-settings" onSubmit={e => {
      e.preventDefault()
      setRange('')
      setTarget('')
      setQuery({ ...draft, sheetName: sheet.sheetName })
      setEditing(false)
    }}>
      <div className="pv-bar">
        <label>显示列 <select aria-label="选择显示列" multiple value={draft.columns ?? []}
          onChange={e => setDraft({ ...draft, columns: Array.from(e.target.selectedOptions, item => item.value) })}>{options}</select></label>
        <label>求和列 <select value={draft.sumColumn ?? ''} onChange={e => setDraft({ ...draft, sumColumn: e.target.value || undefined })}>
          <option value="">不求和</option>{options}</select></label>
        <button type="button" className="button secondary" disabled={(draft.filters?.length ?? 0) >= 8}
          onClick={() => setDraft({ ...draft, filters: [...(draft.filters ?? []), { column: keys[0], operator: 'CONTAINS', value: '' }] })}>添加条件</button>
        <button className="button primary" disabled={pending || !draft.columns?.length || draft.columns.length > 64}>应用</button>
      </div>
      <small>按住 Ctrl 或 ⌘ 可多选，最多 64 列。所有条件同时满足，求和忽略日期与非数值。</small>
      {draft.filters?.map((filter, i) => <div className="pv-bar" key={i}>
        <select aria-label="筛选列" value={filter.column} onChange={e => patchFilter(i, { column: e.target.value })}>{options}</select>
        <select aria-label="比较方式" value={filter.operator} onChange={e => patchFilter(i, { operator: e.target.value as Filter['operator'], value: '' })}>
          {Object.entries(comparisons).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
        </select>
        {!filter.operator.endsWith('EMPTY') && <input type={filter.operator.startsWith('DATE_') ? 'date' : 'text'}
          required aria-label="筛选值" placeholder="筛选值" maxLength={256}
          value={filter.value} onChange={e => patchFilter(i, { value: e.target.value })}/>}
        <button type="button" className="icon-button" aria-label="移除条件"
          onClick={() => setDraft({ ...draft, filters: draft.filters?.filter((_, j) => i !== j) })}><X size={16}/></button>
      </div>)}
    </form>}
    <div ref={grid} className="pv-grid">
      <table>
        <thead><tr><th>行号</th>{columns.map(c => <th scope="col" key={c}>{c}</th>)}</tr></thead>
        <tbody>{rows.records.map(row => <tr key={row.number}>
          <th scope="row" title="回到原文行"><button onClick={() => locate(columns[0] + row.number + ':' + columns.at(-1) + row.number)}>{row.number}</button></th>
          {row.cells.map((cell, index) => {
            const col = columnNumber(columns[index])
            const match = selected && row.number >= selected.top && row.number <= selected.bottom && col >= selected.start && col <= selected.end
            return <td className={match ? 'pv-selected' : ''} key={columns[index]} title={columns[index] + row.number}>{cell}</td>
          })}
        </tr>)}</tbody>
      </table>
      {!rows.records.length && <p className="pv-loading">没有符合条件的行。</p>}
    </div>
    <footer className="pv-bar">
      <span role="status">{pending ? '查询中…' : `共 ${rows.total} 行 · ${columns.length} / ${keys.length} 列`}</span>
      {sheet.sum !== null && <strong>{query.sumColumn} 列合计 {sheet.sum}（{sheet.numericCount} 个数值）</strong>}
      {!pending && selected && !rows.records.some(r => r.number >= selected.top && r.number <= selected.bottom)
        && <small>本页没有目标行</small>}
      <div className="pv-tools">
        <button className="icon-button" disabled={pending || rows.page <= 1} aria-label="上一页" onClick={() => navigate(rows.page - 1)}><ChevronLeft size={16}/></button>
        {rows.page} / {Math.max(1, Math.ceil(rows.total / rows.size))}
        <button className="icon-button" disabled={pending || rows.page * rows.size >= rows.total} aria-label="下一页" onClick={() => navigate(rows.page + 1)}><ChevronRight size={16}/></button>
      </div>
    </footer>
  </section>
}
