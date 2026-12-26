import { useState } from 'react'
import { ArrowRightLeft, Plus, Search, Table2, X } from 'lucide-react'
import { message, usePage } from '../access'
import { request, type PageResult } from '../api'
import { InsightPager, type Scope } from './InsightPager'

const endpoint = '/knowledge-bases/tables'
const aggregates: Record<string, string> = {
  COUNT: '行数', DISTINCT: '去重计数', SUM: '合计', AVG: '平均', MIN: '最小值', MAX: '最大值', RATE: '匹配占比',
}
const operators: Record<string, string> = {
  EQ: '等于', NE: '不等于', CONTAINS: '包含', GT: '大于', GTE: '大于等于', LT: '小于', LTE: '小于等于',
  MONTH: '月份', EMPTY: '为空', NOT_EMPTY: '不为空',
}
const types: Record<string, string> = { TEXT: '文本', NUMBER: '数值', DATE: '日期', BOOLEAN: '布尔', MIXED: '混合', EMPTY: '空' }
type Source = { id: string; fileName: string }
type Filter = { column: string; operator: string; value: string }
type Field = { key: string; label: string; type: string }
type Group = { group: string; value: string | null; count: number; included: number; cellRange?: string }
type Row = {
  cells: Record<string, string>; sheetName: string; cellRange: string
  comparison?: { status: string; sheetName: string; cellRange?: string; previous: Record<string, string> }
}
type Plan = {
  filters: Filter[]; groupBy: string; aggregate: string; metric: string; rateValue: string; sortBy: string; descending: boolean
}
type Result = {
  sheets: string[]; sheetName: string; headerRow: number; comparisonSheets: string[]; columns: Field[]
  warnings: string[]; plan: Plan; matchedRows: number; rows: PageResult<Row>; groups: PageResult<Group>
  summary: { total?: Group; added: number; changed: number; removed: number; unchanged: number }
}

function TablePicker({ token, knowledgeBaseId, title, source, onChange }: Scope & {
  title: string; source?: Source; onChange: (file?: Source) => void
}) {
  const [name, setName] = useState('')
  const { data, loading, search, error, setPage } = usePage<Source>(token, endpoint, { knowledgeBaseId })
  const records = data?.records ?? []
  const choices = source && !records.some(row => row.id === source.id) ? [source, ...records] : records
  return <>
    <form className="insight-inline" onSubmit={e => { e.preventDefault(); search({ name: name.trim() }) }}>
      <label>{title}
        <select value={source?.id ?? ''} onChange={e => onChange(choices.find(item => item.id === e.target.value))}>
          <option value="">{loading ? '加载中…' : '选择表格文档'}</option>
          {choices.map(item => <option key={item.id} value={item.id}>{item.fileName}</option>)}
        </select>
      </label>
      <input value={name} placeholder="按名称查找 Excel" aria-label={title + '名称'} onChange={e => setName(e.target.value)}/>
      <button className="button secondary" disabled={loading}><Search size={15}/>查找</button>
      {data && data.total > data.size && <InsightPager data={data} busy={loading} onPage={setPage}/>}
    </form>
    {error && <p role="alert">{error}</p>}
    {!loading && !error && data?.total === 0 && <p>没有匹配的表格。仅支持索引已就绪、未经人工编辑且全部切片启用的有效 Excel 文档。</p>}
  </>
}

function FieldMenu({ fields, value, onChange, label, extra }: {
  fields: Field[]; value: string; onChange: (v: string) => void; label: string; extra?: 'group' | 'sort'
}) {
  return <select aria-label={label} value={value} onChange={e => onChange(e.target.value)}>
    <option value="">{label}</option>
    {extra === 'sort' && <option value="VALUE">按统计结果</option>}
    {fields.map(f => <option key={f.key} value={f.key}>{f.key} · {f.label}</option>)}
    {extra === 'group' && fields.filter(f => f.type === 'DATE' || f.type === 'MIXED').map(f =>
      <option key={'m' + f.key} value={'MONTH:' + f.key}>按月 · {f.label}</option>)}
  </select>
}

export function StructuredTable(scope: Scope) {
  const [source, setSource] = useState<Source>()
  return <>
    <header className="insight-heading"><h3><Table2 size={18}/>表格分析</h3></header>
    <p>直接按工作表原值筛选、统计或对照。每次查询和翻页各消耗一次检索额度。</p>
    <TablePicker {...scope} title="分析文档" source={source} onChange={setSource}/>
    {source && <Editor {...scope} key={source.id} documentId={source.id}/>}
  </>
}

function Editor({ token, knowledgeBaseId, documentId }: Scope & { documentId: string }) {
  const [question, setQuestion] = useState('')
  const [sheet, setSheet] = useState('')
  const [header, setHeader] = useState('')
  const [schema, setSchema] = useState<Result>()
  const [filters, setFilters] = useState<Filter[]>([])
  const [group, setGroup] = useState('')
  const [aggregate, setAggregate] = useState('')
  const [metric, setMetric] = useState('')
  const [rate, setRate] = useState('')
  const [sort, setSort] = useState('')
  const [order, setOrder] = useState('')
  const [comparison, setComparison] = useState(false)
  const [baseline, setBaseline] = useState<Source>()
  const [previousSheet, setPreviousSheet] = useState('')
  const [previousKey, setPreviousKey] = useState('')
  const [previousHeader, setPreviousHeader] = useState('')
  const [key, setKey] = useState('')
  const [changesOnly, setChangesOnly] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState<Result>()
  const [last, setLast] = useState<Record<string, unknown>>({})
  const fields = schema?.columns ?? []

  function clear() {
    setQuestion(''); setFilters([]); setSort(''); setOrder('')
    setGroup(''); setAggregate(''); setMetric(''); setRate('')
    setKey(''); setComparison(false); setResult(undefined); setError('')
  }

  async function run(payload: Record<string, unknown>, page = 1) {
    setBusy(true)
    setError('')
    try {
      const data = await request<Result>(endpoint + '/query', {
        token, method: 'POST', json: { knowledgeBaseId, documentId, ...payload, page, size: 20 },
      })
      setResult(data)
      setLast(payload)
      setSchema(data)
    } catch (err) {
      setError(message(err))
      setResult(undefined)
    } finally { setBusy(false) }
  }

  const selection = { sheetName: sheet.trim() || undefined, headerRow: header ? Number(header) : undefined }
  function execute() {
    if (comparison && !baseline) { setError('请选择基准文档'); return }
    void run({
      ...selection, question: question.trim() || undefined, filters, sortBy: sort || undefined,
      descending: order ? order === 'desc' : undefined,
      ...(comparison ? {
        key: key || undefined, differencesOnly: changesOnly, compare: {
          documentId: baseline?.id, sheetName: previousSheet.trim() || undefined,
          key: previousKey.trim() || undefined, headerRow: previousHeader ? Number(previousHeader) : undefined,
        },
      } : {
        aggregate: aggregate || undefined, groupBy: group || undefined,
        metric: aggregate && aggregate !== 'COUNT' ? metric || undefined : undefined,
        rateValue: aggregate === 'RATE' ? rate || undefined : undefined,
      }),
    })
  }
  function update(i: number, patch: Partial<Filter>) {
    setFilters(items => items.map((item, j) => j === i ? { ...item, ...patch } : item))
  }

  return <>
    <fieldset className="insight-editor" disabled={busy}>
      <div className="insight-inline">
        <label>工作表<input list="insight-sheets" placeholder="默认首张可见表" value={sheet} onChange={e => {
          setSheet(e.target.value); clear(); setSchema(undefined)
        }}/></label>
        <datalist id="insight-sheets">{schema?.sheets.map(s => <option key={s}>{s}</option>)}</datalist>
        <label>表头行<input aria-label="表头行" type="number" min={0} value={header} placeholder="自动识别" onChange={e => {
          setHeader(e.target.value); clear(); setSchema(undefined)
        }}/></label>
        <button type="button" className="button secondary" onClick={() => { clear(); void run(selection) }}>预览原表</button>
        <small>表头行从 1 开始，无表头填 0。</small>
      </div>
      <div className="insight-inline">
        <input className="insight-grow" value={question} aria-label="表格问题" maxLength={500}
          placeholder="输入问题，如“按月份统计销售额”或“金额超过 500 元的订单”"
          onChange={e => setQuestion(e.target.value)} onKeyDown={e => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) execute() }}/>
        <button type="button" className="button primary" onClick={execute}><Search size={16}/>{comparison ? '对比表格' : '执行查询'}</button>
        <button type="button" className="button secondary" onClick={clear}>重置条件</button>
      </div>
      {!!fields.length && <>
        <div className="insight-inline">
          <button type="button" className="button secondary" disabled={filters.length >= 8}
            onClick={() => setFilters([...filters, { column: fields[0].key, operator: 'EQ', value: '' }])}>
            <Plus size={15}/>筛选条件
          </button>
          <FieldMenu fields={fields} value={sort} label="排序字段" extra={comparison ? undefined : 'sort'} onChange={setSort}/>
          <select aria-label="排序顺序" value={order} onChange={e => setOrder(e.target.value)}>
            <option value="">默认顺序</option><option value="asc">升序</option><option value="desc">降序</option>
          </select>
          <label className="insight-check"><input type="checkbox" checked={comparison} onChange={e => {
            setComparison(e.target.checked); if (sort === 'VALUE') setSort('')
          }}/><ArrowRightLeft size={15}/>跨表对比</label>
        </div>
        {filters.map((f,i) => <div className="insight-inline" key={i}>
          <span>{i ? '并且' : '满足'}</span>
          <FieldMenu fields={fields} label="筛选字段" value={f.column} onChange={column => update(i, { column })}/>
          <select aria-label="比较方式" value={f.operator} onChange={e => update(i, { operator: e.target.value })}>
            {Object.entries(operators).map(([op,label]) => <option key={op} value={op}>{label}</option>)}
          </select>
          {!f.operator.endsWith('EMPTY') && <input value={f.value} placeholder={f.operator === 'MONTH' ? '如 2026-12 或 12' : '数字、日期或文字'}
            aria-label="比较值" onChange={e => update(i, { value: e.target.value })}/>}
          <button type="button" className="icon-button" aria-label="删除条件"
            onClick={() => setFilters(filters.filter((_, j) => i !== j))}><X size={16}/></button>
        </div>)}
        {comparison ? <>
          <TablePicker token={token} knowledgeBaseId={knowledgeBaseId} title="基准文档" source={baseline}
            onChange={v => { setBaseline(v); setPreviousSheet(''); setPreviousKey(''); setPreviousHeader('') }}/>
          <div className="insight-inline">
            <FieldMenu fields={fields} value={key} label="当前唯一键（默认首列）" onChange={setKey}/>
            <label>基准表<input value={previousSheet} placeholder="默认首张可见表" list="insight-old-sheets"
              onChange={e => setPreviousSheet(e.target.value)}/></label>
            <datalist id="insight-old-sheets">{(baseline?.id === documentId ? schema?.sheets : schema?.comparisonSheets)?.map(s =>
              <option key={s}>{s}</option>)}</datalist>
            <label>基准表头行<input type="number" min={0} placeholder="自动识别" value={previousHeader} onChange={e => setPreviousHeader(e.target.value)}/></label>
            <label>基准唯一键<input value={previousKey} placeholder="默认同名列" onChange={e => setPreviousKey(e.target.value)}/></label>
            <label className="insight-check"><input type="checkbox" checked={changesOnly}
              onChange={e => setChangesOnly(e.target.checked)}/>只看差异</label>
          </div>
        </> : <div className="insight-inline">
          <FieldMenu fields={fields} label="分组字段" extra="group" value={group} onChange={setGroup}/>
          <select aria-label="统计方法" value={aggregate} onChange={e => setAggregate(e.target.value)}>
            <option value="">统计方法</option>
            {Object.entries(aggregates).map(([op,label]) => <option value={op} key={op}>{label}</option>)}
          </select>
          {aggregate && aggregate !== 'COUNT' && <FieldMenu fields={fields} value={metric} onChange={setMetric} label="统计字段"/>}
          {aggregate === 'RATE' && <input value={rate} placeholder="占比匹配值" aria-label="占比匹配值" onChange={e => setRate(e.target.value)}/>}
        </div>}
      </>}
    </fieldset>
    {error && <p role="alert">{error}</p>}
    {busy && <p role="status">正在读取原表…</p>}
    {!schema && <small>预览原表后，可按列筛选、分组统计，或选择同库另一张表对比。</small>}
    {result && !busy && <Rows data={result} comparing={!!last.compare} onPage={p => void run(last,p)}/>}
  </>
}

function Rows({ data, comparing, onPage }: { data: Result; comparing: boolean; onPage: (page: number) => void }) {
  const { sheetName, headerRow, plan, summary, rows, columns, groups } = data
  const label = (key: string) => key?.startsWith('MONTH:') ? '按月 · ' + field(key.slice(6)) : field(key)
  const field = (key: string) => columns.find(f => f.key === key)?.label ?? key
  const number = (value?: string | null) => value == null ? '—' : value + (plan.aggregate === 'RATE' ? '%' : '')
  const conditions = [
    ...plan.filters.map(f => [field(f.column), operators[f.operator], f.operator.endsWith('EMPTY') ? '' : f.value].join(' ')),
    plan.groupBy && '分组 · ' + label(plan.groupBy), plan.rateValue && '匹配 · ' + plan.rateValue,
    plan.sortBy && (plan.sortBy === 'VALUE' ? '统计结果' : field(plan.sortBy)) + (plan.descending ? '降序' : '升序'),
  ].filter(Boolean)
  const displayed = columns.filter(c => !rows.records.length || Object.hasOwn(rows.records[0].cells, c.key))
  return <>
    <div className="insight-inline">
      <h4>{sheetName} · {data.matchedRows} 行</h4>
      <small>{headerRow ? '表头位于第 ' + headerRow + ' 行' : '无表头'} · {columns.length} 列</small>
      {conditions.map((value,i) => <span className="insight-tag" key={i}>{value}</span>)}
    </div>
    {data.warnings.map(w => <small key={w}>{w}</small>)}
    {comparing && <p>新增 {summary.added} · 变更 {summary.changed} · 移除 {summary.removed} · 相同 {summary.unchanged}</p>}
    {summary.total && <div className="insight-inline">
      <strong>{plan.metric && field(plan.metric) + ' · '}{aggregates[plan.aggregate]} {number(summary.total.value)}</strong>
      <small>实际参与 {summary.total.included} 行{summary.total.cellRange && ' · 首行 ' + summary.total.cellRange}</small>
    </div>}
    {!!groups.records.length && <div className="insight-scroll">
      <table><thead><tr><th>分组</th><th>{aggregates[plan.aggregate]}</th><th>参与行数 / 匹配行数</th><th>首行位置</th></tr></thead>
        <tbody>{groups.records.map((g,i) => <tr key={i}><td>{g.group}</td><td>{number(g.value)}</td><td>{g.included} / {g.count}</td><td>{g.cellRange ?? '—'}</td></tr>)}</tbody>
      </table>
    </div>}
    {rows.records.length ? <div className="insight-scroll">
      <table><thead><tr><th>原文位置</th>{comparing && <th>差异</th>}{displayed.map(f =>
        <th key={f.key}>{f.label}<small>{f.key} · {types[f.type]}</small></th>)}</tr></thead>
        <tbody>{rows.records.map(({ cells, sheetName, cellRange, comparison },i) => <tr key={i}>
          <td>{sheetName} · {cellRange}</td>
          {comparison && <td>{comparison.status}{comparison.cellRange && <small>基准 · {comparison.sheetName} · {comparison.cellRange}</small>}</td>}
          {displayed.map(f => <td key={f.key}>
            {comparison && Object.hasOwn(comparison.previous,f.key) && <del>{comparison.previous[f.key] || '空白'}</del>}
            {cells[f.key] || '—'}
          </td>)}
        </tr>)}</tbody>
      </table>
    </div> : <p className="insight-empty">没有符合条件的明细。</p>}
    <InsightPager data={rows} busy={false} onPage={onPage}/>
  </>
}
