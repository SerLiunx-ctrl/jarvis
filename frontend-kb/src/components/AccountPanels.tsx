import { useEffect, useRef, useState, type ReactNode } from 'react'
import { ChevronLeft, ChevronRight, CircleAlert, LoaderCircle, LogOut, RefreshCw, ShieldCheck, X } from 'lucide-react'
import { request } from '../api'
import { message, quotaGroups, quotaNames, quotaValue, useAccount, usePage, type AccountAccess, type SessionInfo } from '../access'
import { Modal } from './Dialogs'
import './Access.css'

export function date(value?: string | null) {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
}

export function Feedback({ loading, error, refresh }: { loading?: boolean; error: string; refresh?: () => void }) {
  return error ? <div className="notice error-notice" role="alert"><span>{error}</span>
    {refresh && <button type="button" className="text-button" onClick={refresh}>重试</button>}</div>
    : loading ? <div className="iam-placeholder" role="status"><LoaderCircle className="spin" size={16} /> 读取中…</div> : null
}

export function Drawer({ title, subtitle, children, footer, close, busy }: {
  title: string; subtitle?: string; children: ReactNode; footer: ReactNode; close: () => void; busy: boolean
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const element = dialog.current
    element?.showModal()
    return () => element?.close()
  }, [])
  return <dialog ref={dialog} className="iam iam-drawer" aria-label={title}
    onCancel={e => { e.preventDefault(); if (!busy) close() }}>
    <header><div><h2>{title}</h2>{subtitle && <p>{subtitle}</p>}</div>
      <button className="icon-button" aria-label="关闭" disabled={busy} onClick={close}><X size={19} /></button></header>
    {children}
    <footer>{footer}</footer>
  </dialog>
}

export function PageTable<T>({ resource, headings, children }: {
  resource: ReturnType<typeof usePage<T>>; headings: string[]; children: (row: T) => ReactNode
}) {
  const { data, page, size, setPage, setSize } = resource
  const pages = Math.max(1, Math.ceil((data?.total ?? 0) / size))
  if (!data || resource.loading || resource.error) return <Feedback {...resource} />
  return <>
    <div className={'iam-table' + (headings.at(-1) === '操作' ? ' iam-table-actions' : '')}><table>
      <thead><tr>{headings.map(label => <th key={label} scope="col">{label}</th>)}</tr></thead>
      <tbody>{data.records.map(children)}</tbody>
    </table></div>
    {!data.records.length && <div className="iam-placeholder">暂无记录</div>}
    <form className="iam-row iam-pagination" onSubmit={e => {
      e.preventDefault()
      setPage(Number(new FormData(e.currentTarget).get('page')))
    }}>
      <span>共 {data.total} 条</span>
      <select aria-label="每页条数" value={size} onChange={e => setSize(Number(e.target.value))}>
        {[10,20,50,100].map(n => <option key={n} value={n}>{n} 条 / 页</option>)}
      </select>
      <button type="button" className="icon-button" disabled={page <= 1} aria-label="上一页" onClick={() => setPage(page - 1)}><ChevronLeft size={16} /></button>
      <span>{page} / {pages}</span>
      <button type="button" className="icon-button" disabled={page >= pages} aria-label="下一页" onClick={() => setPage(page + 1)}><ChevronRight size={16} /></button>
      {pages > 1 && <><input key={page} name="page" aria-label="页码" type="number" required defaultValue={page} min={1} max={pages} />
        <button className="text-button">跳转</button></>}
    </form>
  </>
}

export function UsageMeter({ name, used, limit, label }: {
  name: string; used?: number; limit?: number; label?: string
}) {
  const ratio = limit && limit > 0 && used !== undefined ? used / limit : 0
  const full = ratio >= 1 || (limit === 0 && !!used)
  const warn = name !== 'accounts' && (used !== undefined || name === 'fileBytes')
  return <div className={'iam-meter' + (!warn ? '' : full ? ' iam-full' : ratio >= .8 ? ' iam-warn' : '')}>
    {label && <div className="iam-between"><strong>{label}</strong><small>
      {!warn ? '' : limit === 0 ? '未开放' : full ? '已达上限' : ratio >= .8 ? '即将用尽' : ''}</small></div>}
    <div>{used !== undefined && <><b>{quotaValue(name, used)}</b> / </>}{quotaValue(name, limit)}</div>
    {used !== undefined && <div className="iam-track"><i style={{ width: Math.min(100, (full ? 1 : ratio) * 100) + '%' }} /></div>}
  </div>
}

export function Usage({ account }: { account: AccountAccess }) {
  const { usage, limits } = account
  const reset = new Date()
  reset.setUTCHours(24, 0, 0, 0)
  const resetAt = reset.toLocaleString('zh-CN', { month: 'long', day: 'numeric', hour: '2-digit',
    minute: '2-digit', hourCycle: 'h23', timeZoneName: 'short' })
  return <>
    <p className="iam-help">存储包含原文件与历史版本。同一文件被多个知识库引用时只计一份原件。清理前请先解除引用。</p>
    {quotaGroups.map(group => <section key={group.name} className="iam-panel">
      <header><h2>{group.name}</h2></header>
      <div className="iam-usage-grid">{group.keys.map(key => <UsageMeter key={key} name={key}
        used={key === 'fileBytes' ? undefined : usage[key]} limit={limits[key]} label={quotaNames[key]} />)}</div>
    </section>)}
    <p className="iam-help">并发占用在任务结束后释放。每日额度按 UTC 自然日重置（北京时间 08:00），下次重置时间为 {resetAt}。需要提高配额时可联系管理员。</p>
  </>
}

export function Profile({ account }: { account: AccountAccess }) {
  return <section className="iam-panel">
    <header><h2>基本信息</h2><span className="iam-row"><ShieldCheck size={16} />{account.enabled ? '已启用' : '已停用'}</span></header>
    <dl className="iam-details">
      <div><dt>用户名</dt><dd>{account.username}</dd></div>
      <div><dt>角色</dt><dd>{account.roles.join('、') || '未分配'}</dd></div>
      <div><dt>配额模板</dt><dd>{account.templateName}</dd></div>
      <div><dt>注册时间</dt><dd>{date(account.createdAt)}</dd></div>
      <div><dt>最近登录</dt><dd>{date(account.lastLoginAt)}</dd></div>
      <div><dt>账号 ID</dt><dd><code>{account.accountId}</code></dd></div>
    </dl>
  </section>
}

export function Sessions({ token, accountId }: { token: string; accountId?: string }) {
  const path = accountId ? '/admin/sessions' : '/account/sessions'
  const list = usePage<SessionInfo>(token, path, { accountId })
  const me = useAccount()
  const [revoking, setRevoking] = useState<SessionInfo | 'all'>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const all = revoking === 'all'
  const revokeCurrent = all ? (!accountId || me.accountId === accountId) : revoking?.current
  async function revoke() {
    if (busy || !revoking) return
    setBusy(true)
    setError('')
    try {
      await request(path + (all ? '/all' : ''), { token, method: 'DELETE', query: {
        accountId, sessionId: all ? undefined : revoking.sessionId,
      } })
      if (revokeCurrent) window.dispatchEvent(new CustomEvent('jarvis:session-ended', { detail: token }))
      else { setRevoking(undefined); list.refresh() }
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <section className="iam-panel">
    <header><h2>登录会话</h2><div className="iam-row">
      <button type="button" className="icon-button" aria-label="刷新会话" onClick={list.refresh}><RefreshCw size={15} /></button>
      <button className="text-button iam-danger" disabled={!list.data?.total}
        onClick={() => { setError(''); setRevoking('all') }}><LogOut size={14} />退出全部会话</button>
    </div></header>
    <PageTable resource={list} headings={['会话', '登录时间', '过期时间', '操作']}>{session =>
      <tr key={session.sessionId}>
        <td>{session.current ? <span className="iam-tag">当前会话</span> : <code>{session.sessionId.slice(0,8)}</code>}</td>
        <td>{date(session.issuedAt)}</td><td>{date(session.expiresAt)}</td>
        <td><button className="text-button" onClick={() => { setError(''); setRevoking(session) }}>退出</button></td>
      </tr>}</PageTable>
    {revoking && <Modal title="确认退出会话" onClose={() => { if (!busy) setRevoking(undefined) }}>
      <h2>确认退出{all ? '全部' : '该'}会话？</h2>
      <p className="modal-lead">{revokeCurrent ? '当前设备也会退出，需要重新登录。' : '对应设备需要重新登录才能继续访问。'}</p>
      <Feedback error={error} />
      <div className="modal-actions">
        <button className="button secondary" disabled={busy} onClick={() => setRevoking(undefined)}>取消</button>
        <button className="button destructive" disabled={busy} onClick={() => void revoke()}>确认退出</button>
      </div>
    </Modal>}
  </section>
}

export function PersonalPanel({ token, settings, refresh, appearance }: {
  token: string; settings: boolean; refresh: () => void; appearance: ReactNode
}) {
  const account = useAccount()
  const nearing = Object.keys(account.limits).filter(key =>
    account.limits[key] > 0 && account.usage[key] >= account.limits[key] * .8)
  return <div className="view-enter iam">
    <div className="page-heading">
      <div><h1>{settings ? '账号设置' : '资源用量'}</h1>
        <p>{settings ? '管理外观与登录设备。' : '配额模板 · ' + account.templateName + '　平台和应用共享账号配额。'}</p>
      </div>
      <button className="button secondary" onClick={refresh}><RefreshCw size={15} />刷新</button>
    </div>
    {settings ? <>
      <Profile account={account} />
      <section className="iam-panel"><header>
        <div><h2>界面外观</h2><p>设置主题模式与强调色，自动保存至当前账号。</p></div>{appearance}
      </header></section>
      <Sessions token={token} />
    </> : <>
      {nearing.length > 0 && <p className="iam-warning"><CircleAlert size={16} /> {nearing.map(k => quotaNames[k]).join('、')} 的使用量已达到配额的 80% 或以上。</p>}
      <Usage account={account} />
    </>}
  </div>
}
