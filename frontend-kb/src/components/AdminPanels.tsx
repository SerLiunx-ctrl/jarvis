import { ClusterPanel, AuditExport } from './OperationsPanel'
import { useState, type FormEvent, type ReactNode } from 'react'
import { Plus, RefreshCw, Search, ShieldCheck, Trash2 } from 'lucide-react'
import { request } from '../api'
import {
  message, quotaValue, useAccount, useCatalog, usePage, useResource,
  type AccountAccess, type Capability, type Log, type Monitor, type Role, type Template,
} from '../access'
import { date, Drawer, Feedback, PageTable, Profile, Sessions, Usage, UsageMeter } from './AccountPanels'
import { AccountGrants, ConfirmAction, locked, PermissionGroups, PolicyEditor, QuotaEditor, quotaError, SaveActions } from './PolicyEditors'

export type AdminView = 'users' | 'roles' | 'permissions' | 'templates' | 'monitor' | 'logs'
interface PanelProps {
  token: string
  notify: (message: string) => void
  refreshAccess: () => void
}
type Catalog = NonNullable<ReturnType<typeof useCatalog>['catalog']>

function Heading({ title, text, children }: { title: string; text: string; children?: ReactNode }) {
  return <div className="page-heading"><div><h1>{title}</h1><p>{text}</p></div>{children}</div>
}

function Filters({ search, children }: { search: (filters: Record<string,string>) => void; children: ReactNode }) {
  const [active, setActive] = useState(false)
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const values: Record<string,string> = {}
    new FormData(e.currentTarget).forEach((value, key) => {
      if (String(value).trim()) values[key] = String(value).trim()
    })
    setActive(!!Object.keys(values).length)
    search(values)
  }
  return <form className="iam-row iam-filters" role="search" onSubmit={submit} onReset={() => {
    search({})
    setActive(false)
  }}>
    {children}
    <button type="submit" className="button secondary"><Search size={15} />搜索</button>
    {active && <button type="reset" className="text-button">清除筛选</button>}
  </form>
}

function Logs({ token, target }: { token: string; target?: string }) {
  const [filters,setFilters]=useState<Record<string,string>>({})
  const list = usePage<Log>(token, '/admin/logs', { target })
  return <section className="iam-panel">
    {target ? <header><h2>账号变更记录</h2></header> : <Filters search={value=>{setFilters(value);list.search(value)}}>
      <input type="search" name="operator" placeholder="操作人" aria-label="操作人" />
      <input type="search" name="action" placeholder="操作类型" aria-label="操作类型" />
      <input type="search" name="target" placeholder="操作对象" aria-label="操作对象" />
    </Filters>}
    {!target&&<AuditExport token={token} filters={filters}/>}
    <PageTable resource={list} headings={target ? ['时间','操作人','操作类型','详情'] : ['时间','操作人','操作类型','操作对象','详情']}>{entry =>
      <tr key={entry.id}>
        <td>{date(entry.createdAt)}</td><td>{entry.operator}</td><td>{entry.action}</td>
        {!target && <td className="iam-wrap"><code>{entry.target}</code></td>}
        <td className="iam-wrap">{entry.detail || '—'}</td>
      </tr>}</PageTable>
  </section>
}

const accountTabs = ['基本信息','角色分配','功能权限','开放接口权限','资源配额','使用记录','登录会话'] as const
function UserDrawer({ token, catalog, account, saved, close }: {
  token: string; catalog: Catalog; account: AccountAccess; saved: () => void; close: () => void
}) {
  const [draft, setDraft] = useState(account)
  const [tab, setTab] = useState<typeof accountTabs[number]>('基本信息')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [confirmation, setConfirmation] = useState('')
  const self = useAccount().accountId === account.accountId
  const selected = catalog.roles.filter(role => draft.roleIds.includes(role.id))
  const admin = selected.some(role => role.code === 'SUPER_ADMIN')
  const guest = selected.some(role => role.code === 'GUEST')
  const inherited = new Set(selected.flatMap(role => role.permissions))
  const template = catalog.templates.find(entry => entry.id === draft.templateId)
  async function save() {
    const { accountId, policyVersion, enabled, roleIds, templateId, allow, deny, overrides } = draft
    setBusy(true)
    try {
      await request('/admin/accounts', { token, method: 'PUT',
        json: { accountId, policyVersion, enabled, roleIds, templateId, allow, deny, overrides } })
      saved()
    } finally { setBusy(false) }
  }
  function submit() {
    const issue = !draft.roleIds.length ? '请至少选择一个角色。' : !template ? '请选择配额模板。' : quotaError(draft.overrides)
    setError(issue)
    if (issue) return
    const warnings = []
    if (account.enabled && !draft.enabled) warnings.push('停用账号将结束所有登录会话并停止应用访问。')
    if (!account.admin && admin) warnings.push('授予超级管理员后，该用户可以管理全站账号、权限与配额。')
    if (account.admin && !admin) warnings.push('该用户将失去系统管理权限。')
    if (warnings.length) setConfirmation(warnings.join(''))
    else void save().catch(e => setError(message(e)))
  }
  return <Drawer title={account.username + (self ? '（当前账号）' : '')}
    subtitle={account.roles.join(' · ') + '　/　' + account.templateName} busy={busy} close={close}
    footer={<SaveActions busy={busy} error={error} close={close} save={submit} />}>
    <div className="iam-tabs iam-drawer-tabs">
      {accountTabs.map(label => <button aria-pressed={tab === label} key={label} onClick={() => setTab(label)}>{label}</button>)}
    </div>
    <div key={tab} className="iam-body">
      {tab === '基本信息' && <>
        <Profile account={account} />
        <label className="iam-panel iam-between iam-choice">
          <span><strong>启用账号</strong><small>{self ? '不能停用自己的账号。' : '停用后将撤销登录会话并限制应用访问。'}</small></span>
          <input type="checkbox" checked={draft.enabled} disabled={self || busy} onChange={e => setDraft({ ...draft, enabled: e.target.checked })} />
        </label>
      </>}
      {tab === '角色分配' && <>
        <p className="iam-help">多个角色的权限会合并。访客只可单独分配，切换为访客会清除单独允许的权限。</p>
        <section className="iam-panel">{catalog.roles.map(role => <label key={role.id} className="iam-between iam-choice">
          <span><strong>{role.name}</strong> {role.system && <span className="iam-tag">系统</span>}<small>{role.description}</small></span>
          <input type="checkbox" aria-label={role.name} checked={draft.roleIds.includes(role.id)} disabled={busy}
            onChange={e => {
              const nextGuest = e.target.checked && role.code === 'GUEST'
              const roleIds = e.target.checked ? [...(guest || nextGuest ? [] : draft.roleIds), role.id]
                : draft.roleIds.filter(id => id !== role.id)
              setDraft({ ...draft, roleIds, allow: nextGuest ? [] : draft.allow })
            }} />
        </label>)}</section>
      </>}
      {(tab === '功能权限' || tab === '开放接口权限') && <AccountGrants draft={draft} guest={guest}
        setDraft={setDraft} rolePermissions={inherited}
        options={catalog.permissions.filter(item => item.code.startsWith('open:') === (tab === '开放接口权限'))} />}
      {tab === '资源配额' && <>
        <div className="iam-fields"><label>配额模板
          <select value={draft.templateId} onChange={e => setDraft({ ...draft, templateId: e.target.value })}>
            {catalog.templates.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
          </select>
        </label>
          <button className="text-button" disabled={!Object.keys(draft.overrides).length}
            onClick={() => setDraft({ ...draft, overrides: {} })}>全部继承模板</button>
        </div>
        {template && <QuotaEditor key={template.id} limits={draft.overrides} inherited={template.limits}
          onChange={overrides => setDraft({ ...draft, overrides })} />}
      </>}
      {tab === '使用记录' && <><Usage account={account} /><Logs token={token} target={account.accountId} /></>}
      {tab === '登录会话' && <Sessions token={token} accountId={account.accountId} />}
    </div>
    {confirmation && <ConfirmAction title={'确认修改 ' + account.username} description={confirmation} action={save}
      close={() => setConfirmation('')} />}
  </Drawer>
}

function Users({ token, notify, refreshAccess }: PanelProps) {
  const list = usePage<AccountAccess>(token, '/admin/accounts')
  const { catalog, error, refresh } = useCatalog(token)
  const [editing, setEditing] = useState<string>()
  const [opening, setOpening] = useState(false)
  const [issue, setIssue] = useState('')
  const [detail, setDetail] = useState<AccountAccess>()
  async function open(accountId: string) {
    setEditing(accountId)
    setIssue('')
    setOpening(true)
    try { setDetail(await request<AccountAccess>('/admin/accounts/detail', { token, query: { accountId } })) }
    catch (e) { setIssue(message(e)) }
    finally { setOpening(false) }
  }
  return <>
    <Heading title="用户管理" text="分配角色、单独授权或调整资源配额。">
      <button className="button secondary" onClick={() => { list.refresh(); refresh() }}><RefreshCw size={15} />刷新</button>
    </Heading>
    <Feedback error={error} refresh={refresh} />
    <Feedback error={issue} />
    <section className="iam-panel">
      <Filters search={list.search}>
        <input type="search" name="name" placeholder="按用户名搜索" aria-label="用户名" />
        <select name="enabled" aria-label="账号状态"><option value="">全部状态</option><option value="true">已启用</option><option value="false">已停用</option></select>
        <select name="roleId" aria-label="角色"><option value="">全部角色</option>
          {catalog?.roles.map(role => <option key={role.id} value={role.id}>{role.name}</option>)}</select>
        <select name="templateId" aria-label="配额模板"><option value="">全部配额模板</option>
          {catalog?.templates.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select>
      </Filters>
      <PageTable resource={list} headings={['用户名','角色','配额模板','存储用量','检索并发上限','向量化并发上限','状态','操作']}>{account =>
        <tr key={account.accountId}>
          <td><strong>{account.username}</strong> {account.admin && <ShieldCheck size={15} aria-label="超级管理员" />}</td>
          <td className="iam-wrap">{account.roles.join('、') || '—'}</td><td>{account.templateName}</td>
          <td><UsageMeter name="storageBytes" used={account.usage.storageBytes} limit={account.limits.storageBytes} /></td>
          <td>{quotaValue('searchConcurrency', account.limits.searchConcurrency)}</td>
          <td>{quotaValue('indexConcurrency', account.limits.indexConcurrency)}</td>
          <td><span className={account.enabled ? 'iam-tag iam-enabled' : 'iam-tag iam-disabled'}>{account.enabled ? '已启用' : '已停用'}</span></td>
          <td><button className="text-button" disabled={!catalog || opening}
            onClick={() => void open(account.accountId)}>{opening && editing === account.accountId ? '读取中…' : '管理'}</button></td>
        </tr>}</PageTable>
    </section>
    {detail && catalog && <UserDrawer account={detail} catalog={catalog} token={token} close={() => setDetail(undefined)}
      saved={() => { setDetail(undefined); list.refresh(); refreshAccess(); notify('用户设置已保存') }} />}
  </>
}

function Policies({ token, notify, refreshAccess, role }: PanelProps & { role: boolean }) {
  const path = role ? '/admin/roles' : '/admin/templates'
  const title = role ? '角色' : '配额模板'
  const list = usePage<Role | Template>(token, path)
  const options = useResource<Capability[]>(token, '/admin/permissions')
  const [editing, setEditing] = useState<Role | Template | 'new'>()
  const [removing, setRemoving] = useState<Role | Template>()
  return <>
    <Heading title={role ? '角色管理' : title} text={role ? '按职责组合平台功能与开放接口权限。' : '统一配置资源上限，用户的单独设置优先。'}>
      <button className="button primary" disabled={role && !options.data} onClick={() => setEditing('new')}><Plus size={16} />新建{title}</button>
    </Heading>
    {role && <Feedback error={options.error} refresh={options.refresh} />}
    <section className="iam-panel">
      <Filters search={list.search}><input type="search" name="name" placeholder={'按' + title + '名称搜索'} aria-label={title + '名称'} /></Filters>
      <PageTable resource={list} headings={['名称','说明', ...(role ? ['功能权限','开放接口'] : ['存储容量','检索并发','向量化并发']), '用户数','操作']}>
        {item => <tr key={item.id}>
          <td><strong>{item.name}</strong> {item.system && <span className="iam-tag">系统</span>}</td>
          <td className="iam-wrap">{item.description || '—'}</td>
          {'permissions' in item ? <>
            <td>{item.permissions.filter(code => !code.startsWith('open:')).length} 项</td>
            <td>{item.permissions.filter(code => code.startsWith('open:')).length} 项</td>
          </> : ['storageBytes','searchConcurrency','indexConcurrency'].map(key => <td key={key}>{quotaValue(key, item.limits[key])}</td>)}
          <td>{item.members}</td>
          <td><div className="iam-row">
            <button className="text-button" disabled={role && !options.data} onClick={() => setEditing(item)}>{locked(item) ? '查看' : '编辑'}</button>
            {!item.system && <button className="icon-button danger-icon" aria-label={'删除' + item.name} disabled={item.members > 0}
              title={item.members > 0 ? '请先解除用户关联' : '删除'} onClick={() => setRemoving(item)}><Trash2 size={16} /></button>}
          </div></td>
        </tr>}
      </PageTable>
    </section>
    {editing && <PolicyEditor token={token} role={role} item={editing === 'new' ? undefined : editing}
      options={options.data ?? []} close={() => setEditing(undefined)}
      saved={() => { setEditing(undefined); list.refresh(); refreshAccess(); notify(title + '已保存') }} />}
    {removing && <ConfirmAction title={'删除' + title} description={'确认删除「' + removing.name + '」？此操作无法恢复。'}
      close={() => setRemoving(undefined)} action={async () => {
        await request(path, { token, method: 'DELETE', query: role ? { roleId: removing.id } : { templateId: removing.id } })
        list.refresh()
        notify(title + '已删除')
      }} />}
  </>
}

function Permissions({ token }: PanelProps) {
  const resource = useResource<Capability[]>(token, '/admin/permissions')
  const [open, setOpen] = useState(false)
  return <>
    <Heading title="权限管理" text="查看权限目录。请在角色管理中统一授权，或在用户管理中单独调整。" />
    <div className="iam-tabs">
      <button aria-pressed={!open} onClick={() => setOpen(false)}>功能权限</button>
      <button aria-pressed={open} onClick={() => setOpen(true)}>开放接口权限</button>
    </div>
    <Feedback {...resource} />
    {resource.data && <PermissionGroups options={resource.data.filter(p => p.code.startsWith('open:') === open)} />}
  </>
}

function Monitoring({ token, notify, refreshAccess }: PanelProps) {
  const resource = useResource<Monitor>(token, '/admin/monitor', {}, 30_000)
  const data = resource.data
  const [confirm, setConfirm] = useState(false)
  return <>
    <Heading title="资源监控" text="全站资源与运行任务，每 30 秒自动刷新。">
      <div className="iam-row">
        <button className="button secondary" disabled={resource.loading} onClick={resource.refresh}><RefreshCw size={15} />刷新</button>
        <button className="button primary" onClick={() => setConfirm(true)}>校准用量</button>
      </div>
    </Heading>
    <Feedback {...resource} />
    {data && <section className="iam-panel">
      <header><h2>全站用量</h2></header>
      <div className="iam-usage-grid">
        <UsageMeter label="启用账号 / 总账号" name="accounts" used={data.enabledAccounts} limit={data.accounts} />
        <UsageMeter label="文件存储" name="storageBytes" limit={data.storageBytes} />
        <UsageMeter label="排队任务" name="queued" limit={data.queued} />
      </div>
      <header><h2>并发占用</h2></header>
      <div className="iam-usage-grid">
        <UsageMeter label="检索" name="searchConcurrency" used={data.activeSearches} limit={data.searchLimit} />
        <UsageMeter label="向量化任务" name="indexConcurrency" used={data.activeIndexes} limit={data.indexLimit} />
        <UsageMeter label="模型调用" name="model" used={data.activeModels} limit={data.modelLimit} />
      </div>
    </section>}
    {confirm && <ConfirmAction title="校准用量" description="将重新统计全站账号的资源占用，是否继续？"
      close={() => setConfirm(false)} action={async () => {
        await request('/admin/reconcile', { token, method: 'POST' })
        resource.refresh()
        refreshAccess()
        notify('用量已校准')
      }} />}
  </>
}

export function AdminPanels({ view, ...props }: PanelProps & { view: AdminView }) {
  return <div className="view-enter iam">
    {view === 'users' && <Users {...props} />}
    {(view === 'roles' || view === 'templates') && <Policies {...props} role={view === 'roles'} />}
    {view === 'permissions' && <Permissions {...props} />}
    {view === 'monitor' && <><Monitoring {...props} /><ClusterPanel token={props.token}/></>}
    {view === 'logs' && <><Heading title="操作日志" text="按操作人、操作类型或对象查询管理记录。" /><Logs token={props.token} /></>}
  </div>
}
