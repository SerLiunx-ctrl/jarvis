import { useState, type ReactNode } from 'react'
import { Check, Save } from 'lucide-react'
import { request } from '../api'
import { message, quotaGroups, quotaNames, quotaValue, type AccountAccess, type Capability, type Limits, type Role, type Template } from '../access'
import { Drawer, Feedback } from './AccountPanels'
import { Modal } from './Dialogs'

const units: Record<string, number> = { B: 1, KiB: 1024, MiB: 1024 ** 2, GiB: 1024 ** 3 }
function preferredUnit(value: number) {
  return Object.keys(units).reverse().find(key => value > 0 && value % units[key] === 0) ?? 'MiB'
}
function LimitField({ name, amount, inherited, change }: {
  name: string; amount?: number; inherited?: number; change: (value?: number) => void
}) {
  const bytes = name.endsWith('Bytes')
  const label = quotaNames[name]
  const current = amount ?? inherited ?? 0
  const [unit, setUnit] = useState(bytes ? preferredUnit(current) : 'B')
  const mode = amount === undefined ? 'inherit' : amount === -1 ? 'unlimited' : amount === 0 ? 'blocked' : 'custom'
  return <div className="iam-limit">
    <span>{label}{inherited !== undefined && <small>模板值 {quotaValue(name, inherited)}</small>}</span>
    <select aria-label={label + '模式'} value={mode} onChange={e => {
      const value = e.target.value
      change(value === 'inherit' ? undefined : value === 'unlimited' ? -1 : value === 'blocked' ? 0
        : inherited && inherited > 0 ? inherited : units[unit])
    }}>
      {inherited !== undefined && <option value="inherit">继承模板</option>}
      <option value="custom">指定额度</option><option value="blocked">禁止</option><option value="unlimited">不限</option>
    </select>
    {mode === 'custom' && <div className="iam-row">
      <input type="number" aria-label={label} value={Number.isFinite(amount) ? current / units[unit] : ''}
        min={bytes ? 1 / units[unit] : 1} step={bytes ? 'any' : 1} required
        onChange={e => change(e.target.valueAsNumber * units[unit])} />
      {bytes && <select value={unit} aria-label={label + '单位'} onChange={e => {
        const next = e.target.value
        change(current / units[unit] * units[next])
        setUnit(next)
      }}>{Object.keys(units).map(u => <option key={u}>{u}</option>)}</select>}
    </div>}
  </div>
}

export function QuotaEditor({ limits, inherited, onChange }: {
  limits: Limits; inherited?: Limits; onChange: (value: Limits) => void
}) {
  return <>
    <p className="iam-help">降低额度会限制后续新增操作，已存数据会保留。选择「禁止」将该项设为 0。</p>
    {quotaGroups.map(({ name, keys }) => <section className="iam-panel" key={name}>
      <header><h2>{name}</h2></header>
      {keys.map(key => <LimitField key={key} name={key} amount={limits[key]} inherited={inherited?.[key]}
        change={amount => {
          const next = { ...limits }
          if (amount === undefined) delete next[key]
          else next[key] = amount
          onChange(next)
        }} />)}
    </section>)}
  </>
}

export function quotaError(limits: Limits) {
  const invalid = Object.keys(limits).find(key => !Number.isSafeInteger(limits[key]) || limits[key] < -1)
  return invalid ? quotaNames[invalid] + '需要填写有效的整数，存储容量按字节计算。' : ''
}

export function PermissionGroups({ options, render }: {
  options: Capability[]; render?: (permission: Capability) => ReactNode
}) {
  const groups = new Map<string, Capability[]>()
  for (const item of options) {
    const group = groups.get(item.group) ?? []
    group.push(item)
    groups.set(item.group, group)
  }
  return <>{[...groups].map(([group, items]) => <section className="iam-panel" key={group}>
    <header><h2>{group}</h2><small>{items.length} 项</small></header>
    {items.map(item => <div className="iam-between iam-grant" key={item.code}>
      <div><strong>{item.name}</strong> <code>{item.code}</code>{item.description && <p>{item.description}</p>}</div>
      {render?.(item)}
    </div>)}
  </section>)}</>
}

export function AccountGrants({ options, rolePermissions, draft, setDraft, guest }: {
  options: Capability[]; rolePermissions: Set<string>; draft: AccountAccess; setDraft: (value: AccountAccess) => void; guest: boolean
}) {
  return <>
    <p className="iam-help">{guest ? '访客不能单独授予权限。' : '继承所有已选角色的权限，可逐项允许或拒绝。明确拒绝优先。'}</p>
    <PermissionGroups options={options} render={({ code, name }) => {
      const value = draft.deny.includes(code) ? 'deny' : draft.allow.includes(code) ? 'allow' : 'inherit'
      const inherited = rolePermissions.has(code)
      const granted = value === 'allow' || (value === 'inherit' && inherited)
      return <div className="iam-row">
        <small className={granted ? 'iam-on' : ''}>{granted ? '允许' : '拒绝'}</small>
        {!guest && <select aria-label={name} value={value} onChange={e => {
          const allow = draft.allow.filter(key => key !== code)
          const deny = draft.deny.filter(key => key !== code)
          if (e.target.value === 'allow') allow.push(code)
          if (e.target.value === 'deny') deny.push(code)
          setDraft({ ...draft, allow, deny })
        }}>
          <option value="inherit">继承角色</option><option value="allow">单独允许</option><option value="deny">单独拒绝</option>
        </select>}
      </div>
    }} />
  </>
}

export function SaveActions({ busy, error, close, save, label = '保存更改' }: {
  busy: boolean; error: string; close: () => void; save: () => void; label?: string
}) {
  return <>
    <Feedback error={error} />
    <div className="iam-row">
      <button className="button secondary" disabled={busy} onClick={close}>取消</button>
      <button className="button primary" disabled={busy} onClick={save}><Save size={15} />{busy ? '保存中…' : label}</button>
    </div>
  </>
}

export function ConfirmAction({ title, description, action, close }: {
  title: string; description: string; action: () => Promise<void>; close: () => void
}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function submit() {
    if (busy) return
    setBusy(true)
    setError('')
    try { await action(); close() }
    catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <Modal title={title} onClose={() => { if (!busy) close() }}>
    <h2>{title}</h2><p className="modal-lead">{description}</p>
    <Feedback error={error} />
    <div className="modal-actions"><button className="button secondary" disabled={busy} onClick={close}>取消</button>
      <button className="button destructive" disabled={busy} onClick={() => void submit()}>确认</button></div>
  </Modal>
}

export function locked(item: Role | Template) {
  return ['SUPER_ADMIN', 'GUEST', 'LEGACY'].includes(item.code ?? '')
}
export function PolicyEditor({ token, item, options, close, saved, role }: {
  token: string; item?: Role | Template; options: Capability[]; close: () => void; saved: () => void; role: boolean
}) {
  const [name, setName] = useState(item?.name ?? '')
  const [description, setDescription] = useState(item?.description ?? '')
  const [permissions, setPermissions] = useState(item && 'permissions' in item ? item.permissions : [])
  const [limits, setLimits] = useState<Limits>(item && 'limits' in item ? item.limits :
    Object.fromEntries(quotaGroups.flatMap(group => group.keys).map(key => [key, 0])))
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [open, setOpen] = useState(false)
  const [confirm, setConfirm] = useState(false)
  const readonly = !!item && locked(item)
  const title = (readonly ? '查看' : item ? '编辑' : '新建') + (role ? '角色' : '配额模板')
  async function save() {
    setBusy(true)
    try {
      await request(role ? '/admin/roles' : '/admin/templates', { token, method: item ? 'PUT' : 'POST',
        json: { id: item?.id, name: name.trim(), description: description.trim(), ...(role ? { permissions } : { limits }) } })
      saved()
    } finally { setBusy(false) }
  }
  function submit() {
    const issue = !role && quotaError(limits)
    if (!name.trim() || issue) { setError(issue || '请填写名称。'); return }
    setError('')
    if (item?.members) setConfirm(true)
    else void save().catch(e => setError(message(e)))
  }
  return <Drawer title={title} subtitle={readonly ? '系统保留项，只能查看。' : '更改会立即应用到使用此配置的账号。'}
    busy={busy} close={close} footer={readonly ? <button className="button secondary" onClick={close}>关闭</button>
      : <SaveActions error={error} close={close} save={submit} busy={busy} />}>
    <fieldset className="iam-body" disabled={busy}>
      <div className="iam-fields">
        <label>名称<input disabled={readonly} value={name} onChange={e => setName(e.target.value)} required maxLength={64} /></label>
        <label>说明<input disabled={readonly} value={description ?? ''} onChange={e => setDescription(e.target.value)} maxLength={500} /></label>
      </div>
      {role ? <>
        <div className="iam-between">
          <div className="iam-tabs">
            <button aria-pressed={!open} onClick={() => setOpen(false)}>功能权限</button>
            <button aria-pressed={open} onClick={() => setOpen(true)}>开放接口权限</button>
          </div><span>已选 {permissions.length} 项</span>
        </div>
        <PermissionGroups options={options.filter(item => item.code.startsWith('open:') === open)}
          render={({ code, name }) => <label className="iam-row">
            {permissions.includes(code) && <Check size={14} className="iam-on" />}
            <input type="checkbox" disabled={readonly} aria-label={name} checked={permissions.includes(code)} onChange={e =>
              setPermissions(e.target.checked ? [...permissions, code] : permissions.filter(p => p !== code))} />
          </label>} />
      </> : <fieldset className="iam-quotas" disabled={readonly}><QuotaEditor limits={limits} onChange={setLimits} /></fieldset>}
    </fieldset>
    {confirm && <ConfirmAction title="确认更新配置" description={'本次修改将影响 ' + item?.members + ' 个账号。'} action={save} close={() => setConfirm(false)} />}
  </Drawer>
}
