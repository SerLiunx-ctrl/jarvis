import { ChevronLeft, ChevronRight } from 'lucide-react'
import type { PageResult } from '../api'

export type Scope = { token: string; knowledgeBaseId: string }

export function InsightPager({ data, busy, onPage }: {
  data: Pick<PageResult<unknown>, 'page' | 'size' | 'total'>
  busy: boolean
  onPage: (page: number) => void
}) {
  const last = Math.max(1, Math.ceil(data.total / data.size))
  return (
    <div className="insight-pager">
      <span>共 {data.total} 条</span>
      {last > 1 && <>
        <button type="button" className="icon-button" disabled={busy || data.page <= 1} aria-label="上一页"
          onClick={() => onPage(data.page - 1)}><ChevronLeft size={16}/></button>
        <span>{data.page} / {last}</span>
        <button type="button" className="icon-button" disabled={busy || data.page >= last} aria-label="下一页"
          onClick={() => onPage(data.page + 1)}><ChevronRight size={16}/></button>
      </>}
    </div>
  )
}
