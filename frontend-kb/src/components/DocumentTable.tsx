import { Children, cloneElement, useEffect, useState, type ReactElement, type ReactNode, type TdHTMLAttributes } from 'react'
import { ArrowDown, ArrowUp, ArrowUpDown, Columns3, Pin } from 'lucide-react'
import { request } from '../api'
import { message } from '../access'
import { Modal } from './Dialogs'
import './DocumentTable.css'

type TableId = 'documents' | 'files'
type Column = {
  id: string
  label: string
  width: number
  min: number
  hidden?: boolean
  fixed?: boolean
  sortable?: boolean
}
type View = { columns: Column[]; sortBy: string; sortOrder: string }
type Preferences = { layout: string; retentionDays: number }
const endpoint = '/workspace/preferences'

function defaults(table: TableId): View {
  const library = table === 'documents'
  const columns: Column[] = [
    { id: 'select', label: '选择', min: 40, width: 40, fixed: true },
    { id: 'fileName', label: library ? '文档名称' : '文件名', min: 155, width: 260, sortable: true },
    { id: 'format', label: '格式', min: 74, width: 84, sortable: true },
    { id: 'sizeBytes', label: '大小', min: 85, width: 98, sortable: true },
    ...(library ? [
      { id: 'chunkCount', label: '切片', min: 70, width: 78, sortable: true },
      { id: 'status', label: '状态', min: 115, width: 135, sortable: true },
    ] : [{ id: 'references', label: '知识库引用', min: 105, width: 195 }]),
    { id: 'createdAt', label: library ? '添加时间' : '上传时间', min: 155, width: 170, sortable: true },
    { id: 'actions', label: '操作', min: library ? 92 : 192, width: library ? 92 : 192 },
  ]
  return { columns, sortBy: 'createdAt', sortOrder: 'desc' }
}

const movable = (c: Column) => c.id !== 'select' && c.id !== 'actions'
const clamp = (c: Column, width: number) => Math.min(1200, Math.max(c.min, Math.round(width)))
function restore(table: TableId, saved?: View): View {
  const view = defaults(table)
  if (!Array.isArray(saved?.columns)) return view
  const remaining = view.columns.filter(movable)
  const ordered: Column[] = []
  for (const item of saved.columns) {
    const index = remaining.findIndex(c => c.id === item?.id)
    if (index < 0) continue
    const [c] = remaining.splice(index, 1)
    ordered.push({ ...c, hidden: c.id !== 'fileName' && item.hidden === true, fixed: item.fixed === true,
      width: Number.isFinite(item.width) ? clamp(c, item.width) : c.width })
  }
  const columns = [view.columns[0], ...ordered, ...remaining, view.columns[view.columns.length - 1]]
  return { columns, sortBy: columns.some(c => c.id === saved.sortBy && c.sortable && !c.hidden) ? saved.sortBy : view.sortBy,
    sortOrder: saved.sortOrder === 'asc' ? 'asc' : 'desc' }
}

export function useDocumentTable(table: TableId, token: string, persist: boolean, resetPage: () => void) {
  const [view, setView] = useState(() => defaults(table))
  const [ready, setReady] = useState(!persist)
  const [open, setOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  const [dirty, setDirty] = useState(false)
  const [error, setError] = useState('')
  useEffect(() => {
    let live = true
    setReady(!persist)
    setView(defaults(table))
    setDirty(false)
    if (persist) void request<Preferences>(endpoint, { token }).then(pref => {
      if (live) setView(restore(table, JSON.parse(pref.layout).documentTables?.[table]))
    }).catch(e => { if (live) setError(message(e)) }).finally(() => { if (live) setReady(true) })
    return () => { live = false }
  }, [table, token, persist])

  const update = (next: View) => { setView(next); setDirty(true) }
  const change = (id: string, changes: Partial<Column>) => {
    const columns = view.columns.map(c => c.id === id ? { ...c, ...changes } : c)
    if (changes.hidden && id === view.sortBy) {
      resetPage()
      update({ columns, sortBy: 'createdAt', sortOrder: 'desc' })
    } else update({ ...view, columns })
  }
  const move = (index: number, step: number) => {
    const columns = [...view.columns]
    columns.splice(index + step, 0, ...columns.splice(index, 1))
    update({ ...view, columns })
  }
  const sort = (id: string) => {
    resetPage()
    update({ ...view, sortBy: id, sortOrder: id === view.sortBy && view.sortOrder === 'asc' ? 'desc' : 'asc' })
  }
  async function save() {
    setBusy(true)
    setError('')
    try {
      const current = await request<Preferences>(endpoint, { token })
      const layout = JSON.parse(current.layout)
      const columns = view.columns.filter(movable).map(({ id, width, hidden, fixed }) => ({ id, width, hidden, fixed }))
      layout.documentTables = { ...layout.documentTables, [table]: { ...view, columns } }
      await request(endpoint, { token, method: 'PUT', json: { ...current, layout: JSON.stringify(layout) } })
      setDirty(false)
      setOpen(false)
    } catch (e) { setError(message(e)) } finally { setBusy(false) }
  }
  const slots = defaults(table).columns.map(c => c.id)
  const visible = view.columns.filter(c => !c.hidden).sort((a,b) => Number(!!b.fixed) - Number(!!a.fixed))
  let left = 0
  const cells = visible.map(c => {
    const offset = left
    left += c.width
    return { ...c, slot: slots.indexOf(c.id), style: c.fixed ? { position: 'sticky' as const, left: offset } : {} }
  })
  // 未设置宽度的名称列吸收剩余空间，固定列保持像素宽度，避免横向滚动时互相遮挡。
  const flex = visible.find(c => !c.fixed && c.id === 'fileName' && c.width === 260) ?? visible[visible.length - 1]
  return { ready, ...view, dirty, persist, cells, width: left, flex, sort, change, move, open, setOpen, save, busy, error,
    reset: () => { resetPage(); update(defaults(table)) } }
}
type Layout = ReturnType<typeof useDocumentTable>

export function TableSettings({ layout: l }: { layout: Layout }) {
  return <>
    <button className="button secondary" type="button" onClick={() => l.setOpen(true)} disabled={!l.ready}>
      <Columns3 size={15}/>列设置{l.dirty && l.persist && <span className="dt-dot" aria-label="未保存"/>}
    </button>
    {l.open && <Modal title="列设置" onClose={() => { if (!l.busy) l.setOpen(false) }}>
      <h2>列设置</h2>
      <p className="modal-lead">拖动表头右侧调整列宽，点击表头排序。固定列优先靠左显示。{l.persist ? '保存后同步至当前账号。' : '当前账号仅支持临时调整。'}</p>
      {l.error && <p role="alert">{l.error}</p>}
      <fieldset className="dt-options" disabled={l.busy}>
        {l.columns.map((c,i) => movable(c) && <div key={c.id}>
          <label><input type="checkbox" checked={!c.hidden} disabled={c.id === 'fileName'}
            onChange={e => l.change(c.id, { hidden: !e.target.checked })}/>{c.label}</label>
          <small>{c.width} px</small>
          <button type="button" className="icon-button" title="固定到左侧" aria-label={'固定'+c.label} aria-pressed={!!c.fixed}
            disabled={c.hidden} onClick={() => l.change(c.id, { fixed: !c.fixed })}><Pin size={15}/></button>
          <button type="button" className="icon-button" aria-label={'上移'+c.label} disabled={i === 1} onClick={() => l.move(i, -1)}><ArrowUp size={15}/></button>
          <button type="button" className="icon-button" aria-label={'下移'+c.label} disabled={i === l.columns.length-2} onClick={() => l.move(i, 1)}><ArrowDown size={15}/></button>
        </div>)}
      </fieldset>
      <div className="modal-actions">
        <button className="button secondary" type="button" disabled={l.busy} onClick={l.reset}>恢复默认</button>
        <button className="button primary" type="button" disabled={l.busy} onClick={() => l.persist ? void l.save() : l.setOpen(false)}>
          {l.persist ? '保存布局' : '完成'}
        </button>
      </div>
    </Modal>}
  </>
}

export function TableHead({ layout: l, children }: { layout: Layout; children: ReactNode }) {
  return <>
    <colgroup>{l.cells.map(c => <col key={c.id} style={{width:c.id === l.flex.id ? undefined : c.width}}/>)}</colgroup>
    <thead><tr>{l.cells.map(c => {
      const active = c.id === l.sortBy
      const Icon = active ? (l.sortOrder === 'asc' ? ArrowUp : ArrowDown) : ArrowUpDown
      return <th key={c.id} className={c.fixed ? 'dt-pinned' : ''} style={c.style} scope="col" data-column={c.id}
        aria-sort={active ? (l.sortOrder === 'asc' ? 'ascending' : 'descending') : undefined}>
        {c.id === 'select' ? children : c.sortable ? <button type="button" className="dt-sort" onClick={() => l.sort(c.id)}>
          {c.label}<Icon size={13}/></button> : c.label}
        {movable(c) && <span role="separator" aria-orientation="vertical" tabIndex={0} aria-label={'调整'+c.label+'列宽'}
          aria-valuenow={c.width} aria-valuemin={c.min} aria-valuemax={1200} className="dt-resize"
          onKeyDown={e => {
            if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
              e.preventDefault()
              l.change(c.id, { width: clamp(c, c.width + (e.key === 'ArrowLeft' ? -10 : 10)) })
            }
          }}
          onPointerDown={e => {
            e.preventDefault()
            const target = e.currentTarget
            target.setPointerCapture(e.pointerId)
            const origin = e.clientX, width = target.parentElement!.getBoundingClientRect().width
            target.onpointermove = move => l.change(c.id, { width: clamp(c, width + move.clientX - origin) })
            target.onlostpointercapture = () => { target.onpointermove = null }
          }}/>}
      </th>
    })}</tr></thead>
  </>
}

export function TableRow({ layout, children, className }: { layout: Layout; children: ReactNode; className?: string }) {
  const cells = Children.toArray(children) as ReactElement<TdHTMLAttributes<HTMLTableCellElement>>[]
  return <tr className={className}>{layout.cells.map(c => cloneElement(cells[c.slot], {
    key: c.id, style: c.style, className: 'dt-' + c.id + (c.fixed ? ' dt-pinned' : ''),
  }))}</tr>
}
