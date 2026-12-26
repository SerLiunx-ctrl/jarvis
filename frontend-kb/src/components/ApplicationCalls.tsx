import { useEffect, useState } from 'react'
import { ChevronLeft, ChevronRight, RefreshCw } from 'lucide-react'
import { applicationApi, type ApplicationCall } from '../applicationApi'
import { ApiError, type PageResult } from '../api'
import { TraceLookup } from './ApplicationControls'
import './ApplicationPages.css'

const time = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'medium' })

export function ApplicationCalls({ token, appId, knowledgeBaseId }: {
  token: string; appId?: string; knowledgeBaseId?: string
}) {
  const [page, setPage] = useState(1)
  const [selected, setSelected] = useState<{id: string; appId: string}>()
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<PageResult<ApplicationCall> | null>(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let active = true
    setError('')
    setData(null)
    setSelected(undefined)
    void applicationApi.calls(token, page, appId, knowledgeBaseId).then(result => {
      if (!active) return
      if (page > 1 && !result.records.length) setPage(1)
      else setData(result)
    }).catch(cause => {
      if (active) setError(cause instanceof ApiError ? cause.message : '暂时无法读取调用记录。')
    })
    return () => { active = false }
  }, [token, appId, knowledgeBaseId, page, revision])

  return (
    <section className="integration-calls" aria-label="应用调用记录">
      <header className="integration-pagination">
        <span>近 32 天已认证的请求{data ? ` · 共 ${data.total} 条` : ''}</span>
        <button type="button" className="text-button" onClick={() => setRevision(value => value + 1)}>
          <RefreshCw size={14} aria-hidden="true" />刷新
        </button>
      </header>
      {error ? <p className="integration-error" role="alert">{error}</p>
        : !data ? <p className="integration-empty" role="status">正在加载调用记录…</p>
          : !data.records.length ? <p className="integration-empty">暂无调用记录</p> : (
            <div className="integration-table-wrap">
              <table className="integration-error-table">
                <thead><tr><th>时间</th>{!appId && <th>应用</th>}<th>操作</th><th>状态</th><th>耗时</th></tr></thead>
                <tbody>{data.records.map(row => <tr key={row.id}>
                  <td><time dateTime={row.createdAt}>{time.format(new Date(row.createdAt))}</time></td>
                  {!appId && <td title={row.appId}>{row.appName || '已删除'}</td>}
                  <td><code title={row.operation}>{row.operation.replace('/api/open/v1/knowledge-bases', '/knowledge-bases')}</code>
                    {!knowledgeBaseId && row.knowledgeBaseIds.length > 0 && (
                      <details><summary>{row.knowledgeBaseIds.length} 个知识库</summary>
                        {row.knowledgeBaseIds.map(id => <code key={id}>{id}</code>)}
                      </details>
                    )}
                  </td>
                  <td className={row.success ? 'integration-ok' : 'integration-fail'}>{row.httpStatus}{!row.success && row.httpStatus < 400 && ' 工具失败'}</td>
                  <td><button type="button" className="text-button" aria-label={'查看请求 '+row.id+' 调用链'} title={row.id}
                    onClick={() => setSelected(selected?.id===row.id ? undefined : {id:row.id,appId:row.appId})}>{row.elapsedMs} ms</button></td>
                </tr>)}</tbody>
              </table>
            </div>
          )}
      {selected && <TraceLookup key={selected.id} token={token} appId={selected.appId} initial={selected.id}/>}
      {data && data.total > data.size && (
        <div className="integration-pagination" role="group" aria-label="调用记录分页">
          <button className="icon-button" type="button" disabled={page <= 1} aria-label="上一页" onClick={() => setPage(page - 1)}><ChevronLeft size={15} /></button>
          <span>第 {page} 页 / 共 {Math.ceil(data.total / data.size)} 页</span>
          <button className="icon-button" type="button" disabled={data.total <= page * data.size} aria-label="下一页" onClick={() => setPage(page + 1)}><ChevronRight size={15} /></button>
        </div>
      )}
    </section>
  )
}
