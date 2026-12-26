import { useEffect, useLayoutEffect, useRef, useState, type FormEvent } from 'react'
import { AppWindow, CalendarDays, Check, ChevronLeft, ChevronRight, CircleAlert, Copy, KeyRound, LibraryBig, LoaderCircle, Pencil, Plus, Trash2 } from 'lucide-react'
import { api, ApiError, type ApplicationCredentialResponse, type ApplicationResponse, type KnowledgeBaseResponse, type PageResult } from '../api'
import { Modal } from './Dialogs'
import './ApplicationPages.css'

const PAGE_SIZE = 12
const LIBRARY_PAGE_SIZE = 8
const MAX_APPLICATION_NAME_LENGTH = 100

type ApplicationDialog = { type: 'create' }
  | { type: 'edit'; appId: string; fromLink?: boolean }
  | { type: 'rotate' | 'delete'; application: ApplicationResponse }
  | { type: 'credential'; credential: ApplicationCredentialResponse }

const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })

function errorMessage(error: unknown, fallback: string) {
  return error instanceof ApiError ? error.message : fallback
}

function PageControls({ page, size, total, busy, label, onPage }: {
  page: number; size: number; total: number; busy: boolean; label: string; onPage: (page: number) => void
}) {
  const lastPage = Math.max(1, Math.ceil(total / size))
  return (
    <nav className="integration-pagination" aria-label={label}>
      <span>共 {total} 条</span>
      <div>
        <button type="button" className="icon-button" aria-label="上一页" disabled={busy || page <= 1} onClick={() => onPage(page - 1)}>
          <ChevronLeft size={17} aria-hidden="true" />
        </button>
        <span aria-current="page">{page} / {lastPage}</span>
        <button type="button" className="icon-button" aria-label="下一页" disabled={busy || page >= lastPage} onClick={() => onPage(page + 1)}>
          <ChevronRight size={17} aria-hidden="true" />
        </button>
      </div>
    </nav>
  )
}

function CopyValue({ label, value, notify }: { label: string; value: string; notify: (message: string) => void }) {
  const button = useRef<HTMLButtonElement>(null)
  const [copyState, setCopyState] = useState<'idle' | 'copied' | 'manual'>('idle')

  async function copy() {
    try {
      await navigator.clipboard.writeText(value)
    } catch {
      const text = button.current?.parentElement?.querySelector('code')
      const selection = window.getSelection()
      if (text && selection) {
        const range = document.createRange()
        range.selectNodeContents(text)
        selection.removeAllRanges()
        selection.addRange(range)
      }
      setCopyState('manual')
      return
    }
    setCopyState('copied')
    notify(`${label}已复制`)
  }

  const title = copyState === 'manual' ? `请手动复制${label}` : `复制${label}`
  return (
    <>
      <button ref={button} type="button" className="icon-button integration-copy" title={title} aria-label={title} onClick={() => void copy()}>
        {copyState === 'copied' ? <Check size={15} aria-hidden="true" /> : <Copy size={15} aria-hidden="true" />}
      </button>
      {copyState === 'manual' && <span className="integration-copy-note" role="status">请手动复制</span>}
    </>
  )
}

export function ApplicationsPanel({ token, notify, focusAppId, onFocusAppClose }: {
  token: string
  notify: (message: string) => void
  focusAppId?: string | null
  onFocusAppClose?: () => void
}) {
  const [page, setPage] = useState(1)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<PageResult<ApplicationResponse> | null>(null)
  const [listPending, setListPending] = useState(true)
  const [listError, setListError] = useState('')
  const [actionError, setActionError] = useState('')
  const [mutatingId, setMutatingId] = useState<string | null>(null)
  const [lastFocusAppId, setLastFocusAppId] = useState(focusAppId)
  const [dialog, setDialog] = useState<ApplicationDialog | null>(
    () => focusAppId ? { type: 'edit', appId: focusAppId, fromLink: true } : null,
  )

  if (focusAppId !== lastFocusAppId) {
    setLastFocusAppId(focusAppId)
    if (focusAppId) setDialog({ type: 'edit', appId: focusAppId, fromLink: true })
    else if (dialog?.type === 'edit' && dialog.fromLink) setDialog(null)
  }

  useEffect(() => {
    let active = true
    setListPending(true)
    setListError('')
    void api.listApplications(token, { page, size: PAGE_SIZE }).then(next => {
      if (!active) return
      const lastPage = Math.max(1, Math.ceil(next.total / next.size))
      if (page > lastPage) {
        setPage(lastPage)
        return
      }
      setResult(next)
      setListPending(false)
    }).catch(error => {
      if (!active) return
      setListError(errorMessage(error, '暂时无法加载应用，请重试。'))
      setListPending(false)
    })
    return () => { active = false }
  }, [token, page, revision])

  function reload() {
    setRevision(value => value + 1)
  }

  function closeEditor() {
    setDialog(null)
    if (dialog?.type === 'edit' && dialog.fromLink) onFocusAppClose?.()
  }

  async function toggleApplication(application: ApplicationResponse) {
    setActionError('')
    setMutatingId(application.appId)
    try {
      await api.updateApplication(token, { appId: application.appId, enabled: !application.enabled })
      notify(application.enabled ? '应用已停用' : '应用已启用')
      reload()
    } catch (error) {
      setActionError(errorMessage(error, '暂时无法修改应用状态，请重试。'))
    } finally {
      setMutatingId(null)
    }
  }

  return (
    <section className="integration-page" aria-label="应用管理">
      <header className="integration-heading">
        <div>
          <h1>应用管理</h1>
          <p>为外部应用签发凭据，并管理知识库读写授权。</p>
        </div>
        <button type="button" className="button primary" onClick={() => setDialog({ type: 'create' })}>
          <Plus size={17} aria-hidden="true" />新建应用
        </button>
      </header>

      {actionError && <p className="integration-error" role="alert"><CircleAlert size={17} aria-hidden="true" />{actionError}</p>}

      <div className="integration-applications" aria-busy={listPending}>
        {listPending ? (
          <div className="integration-card integration-empty" role="status"><LoaderCircle className="spin" size={23} aria-hidden="true" /><p>正在加载应用</p></div>
        ) : listError ? (
          <div className="integration-card integration-empty" role="alert">
            <CircleAlert size={23} aria-hidden="true" /><p>{listError}</p>
            <button type="button" className="button secondary" onClick={reload}>重试</button>
          </div>
        ) : result?.records.length ? (
          <div className="library-grid integration-app-grid" role="group" aria-label="已创建的应用">
            {result.records.map(application => (
              <article className="library-card integration-app-card" key={application.appId}>
                <header className="integration-app-header">
                  <span className="integration-tile"><AppWindow size={18} aria-hidden="true" /></span>
                  <h2><button className="integration-app-title" type="button" disabled={mutatingId !== null}
                    onClick={() => setDialog({ type: 'edit', appId: application.appId })}>{application.name}</button></h2>
                  <span className={`integration-status${application.enabled ? ' integration-status--enabled' : ''}`}>
                    {application.enabled ? '已启用' : '已停用'}
                  </span>
                </header>
                <div className="integration-app-id">
                  <span>App ID</span>
                  <code>{application.appId}</code>
                  <CopyValue label="App ID" value={application.appId} notify={notify} />
                </div>
                <div className="integration-app-meta">
                  <span><LibraryBig size={14} aria-hidden="true" />授权 {application.knowledgeBaseIds.length} 个知识库</span>
                  <span><CalendarDays size={14} aria-hidden="true" /><span className="sr-only">创建时间</span><time dateTime={application.createdAt}>{dateFormat.format(new Date(application.createdAt))}</time></span>
                </div>
                <div className="integration-app-actions">
                  <button type="button" className="text-button" disabled={mutatingId !== null}
                    onClick={() => setDialog({ type: 'edit', appId: application.appId })}><Pencil size={14} aria-hidden="true" />编辑</button>
                  <button type="button" className="text-button" disabled={mutatingId !== null}
                    onClick={() => void toggleApplication(application)}>{application.enabled ? '停用' : '启用'}</button>
                  <button type="button" className="icon-button integration-rotate" disabled={mutatingId !== null} title="轮换密钥"
                    aria-label={`轮换 ${application.name} 的密钥`} onClick={() => setDialog({ type: 'rotate', application })}>
                    <KeyRound size={16} aria-hidden="true" /></button>
                  <button type="button" className="icon-button integration-danger-button" disabled={mutatingId !== null} title="删除应用"
                    aria-label={`删除 ${application.name}`} onClick={() => setDialog({ type: 'delete', application })}>
                    <Trash2 size={16} aria-hidden="true" /></button>
                </div>
              </article>
            ))}
          </div>
        ) : (
          <div className="integration-card integration-empty">
            <span className="integration-tile"><AppWindow size={24} aria-hidden="true" /></span>
            <strong>还没有应用</strong><p>创建应用后即可为它分配知识库访问权限。</p>
          </div>
        )}
        {result && result.total > 0 && !listPending && !listError && (
          <PageControls page={result.page} size={result.size} total={result.total} busy={false} label="应用列表分页" onPage={setPage} />
        )}
      </div>

      {(dialog?.type === 'create' || dialog?.type === 'edit') && (
        <ApplicationEditor
          key={dialog.type === 'edit' ? dialog.appId : 'create'}
          token={token}
          appId={dialog.type === 'edit' ? dialog.appId : undefined}
          onClose={closeEditor}
          onSaved={credential => {
            setActionError('')
            if (credential) {
              setPage(1)
              setDialog({ type: 'credential', credential })
              notify('应用已创建')
            } else {
              closeEditor()
              notify('应用设置已保存')
            }
            reload()
          }}
        />
      )}
      {(dialog?.type === 'rotate' || dialog?.type === 'delete') && (
        <ApplicationConfirmation
          token={token}
          action={dialog.type}
          application={dialog.application}
          onClose={() => setDialog(null)}
          onDone={credential => {
            setActionError('')
            setDialog(credential ? { type: 'credential', credential } : null)
            notify(credential ? '应用密钥已轮换' : '应用已删除')
            reload()
          }}
        />
      )}
      {dialog?.type === 'credential' && (
        <ApplicationCredential credential={dialog.credential} notify={notify} onClose={() => setDialog(null)} />
      )}
    </section>
  )
}

function ApplicationEditor({ token, appId, onSaved, onClose }: {
  token: string; appId?: string; onSaved: (credential?: ApplicationCredentialResponse) => void; onClose: () => void
}) {
  const [initial, setInitial] = useState<ApplicationResponse | null>(null)
  const [name, setName] = useState('')
  const [selected, setSelected] = useState<Set<string>>(() => new Set())
  const [loading, setLoading] = useState(Boolean(appId))
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const mounted = useRef(false)
  const title = appId ? '编辑应用' : '新建应用'

  useLayoutEffect(() => {
    mounted.current = true
    return () => { mounted.current = false }
  }, [])

  useEffect(() => {
    if (!appId) return
    let active = true
    void api.getApplication(token, appId).then(application => {
      if (!active) return
      setInitial(application)
      setName(application.name)
      setSelected(new Set(application.knowledgeBaseIds))
      setLoading(false)
    }).catch(cause => {
      if (!active) return
      setError(errorMessage(cause, '暂时无法加载应用设置。'))
      setLoading(false)
    })
    return () => { active = false }
  }, [token, appId])

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (pending) return
    const normalized = name.trim()
    if (!normalized) {
      setError('请输入应用名称。')
      return
    }
    if (Array.from(normalized).length > MAX_APPLICATION_NAME_LENGTH) {
      setError(`应用名称最多可输入 ${MAX_APPLICATION_NAME_LENGTH} 个字符。`)
      return
    }
    setError('')
    setPending(true)
    try {
      const knowledgeBaseIds = [...selected]
      if (initial) {
        const changedBindings = initial.knowledgeBaseIds.length !== selected.size
          || initial.knowledgeBaseIds.some(id => !selected.has(id))
        if (normalized !== initial.name || changedBindings) {
          await api.updateApplication(token, {
            appId: initial.appId,
            name: normalized !== initial.name ? normalized : undefined,
            knowledgeBaseIds: changedBindings ? knowledgeBaseIds : undefined,
          })
        }
        if (mounted.current) onSaved()
      } else if (!appId) {
        const credential = await api.createApplication(token, { name: normalized, knowledgeBaseIds })
        if (mounted.current) onSaved(credential)
      }
    } catch (cause) {
      setError(errorMessage(cause, '暂时无法保存应用，请重试。'))
    } finally {
      setPending(false)
    }
  }

  function toggleLibrary(id: string) {
    setSelected(current => {
      const next = new Set(current)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  return (
    <Modal title={title} wide onClose={() => { if (!pending) onClose() }}>
      <h2>{title}</h2>
      {loading ? (
        <div className="integration-empty" role="status"><LoaderCircle className="spin" size={20} aria-hidden="true" /><p>正在加载应用设置</p></div>
      ) : appId && !initial ? (
        <p className="integration-error integration-modal-message" role="alert"><CircleAlert size={17} aria-hidden="true" />{error}</p>
      ) : (
        <form className="modal-form" onSubmit={save}>
          <label>应用名称<input autoFocus value={name} disabled={pending} required placeholder="例如 客服工作台" onChange={event => setName(event.target.value)} /></label>
          <LibraryBindings token={token} selected={selected} disabled={pending} onToggle={toggleLibrary} />
          {error && <p className="integration-error" role="alert"><CircleAlert size={17} aria-hidden="true" />{error}</p>}
          <div className="modal-actions">
            <button type="button" className="button secondary" disabled={pending} onClick={onClose}>取消</button>
            <button type="submit" className="button primary" disabled={pending}>
              {pending && <LoaderCircle size={16} className="spin" aria-hidden="true" />}{appId ? '保存设置' : '创建应用'}
            </button>
          </div>
        </form>
      )}
    </Modal>
  )
}

function LibraryBindings({ token, selected, disabled, onToggle }: {
  token: string; selected: Set<string>; disabled: boolean; onToggle: (id: string) => void
}) {
  const [page, setPage] = useState(1)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<PageResult<KnowledgeBaseResponse> | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [labels, setLabels] = useState<Map<string, string>>(() => new Map())

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    void api.listKnowledgeBases(token, { page, size: LIBRARY_PAGE_SIZE }).then(next => {
      if (!active) return
      setResult(next)
      setLabels(current => {
        const labels = new Map(current)
        for (const library of next.records) labels.set(library.id, library.name)
        return labels
      })
      setLoading(false)
    }).catch(cause => {
      if (!active) return
      setError(errorMessage(cause, '暂时无法加载可授权的知识库。'))
      setLoading(false)
    })
    return () => { active = false }
  }, [token, page, revision])

  return (
    <fieldset className="integration-bindings" disabled={disabled}>
      <legend>授权知识库</legend>
      <p>应用可读写和删除已绑定且开启对外访问的知识库及其文档。</p>
      <div className="integration-binding-list" aria-busy={loading}>
        {loading ? <p role="status">正在加载知识库…</p> : error ? (
          <div className="integration-binding-error" role="alert">{error}
            <button className="text-button" type="button" onClick={() => setRevision(value => value + 1)}>重试</button>
          </div>
        ) : result?.records.length ? result.records.map(library => (
          <label className="integration-binding-option" key={library.id}>
            <input type="checkbox" checked={selected.has(library.id)} onChange={() => onToggle(library.id)} />
            <span>{library.name}</span>
            {!library.enabled && <small>未开放</small>}
          </label>
        )) : <p>还没有可绑定的知识库。</p>}
        {result && result.total > result.size && !loading && !error && (
          <PageControls page={result.page} size={result.size} total={result.total} busy={disabled} label="授权知识库分页" onPage={setPage} />
        )}
      </div>
      <div className="integration-selected">
        <span>已选 {selected.size} 个知识库</span>
        {selected.size > 0 && (
          <details>
            <summary>查看已选</summary>
            <ul>{[...selected].map(id => (
              <li key={id}><span>{labels.get(id) ?? id}</span><button type="button" className="text-button" onClick={() => onToggle(id)}>移除</button></li>
            ))}</ul>
          </details>
        )}
      </div>
    </fieldset>
  )
}

function ApplicationConfirmation({ token, action, application, onDone, onClose }: {
  token: string; action: 'rotate' | 'delete'; application: ApplicationResponse
  onDone: (credential?: ApplicationCredentialResponse) => void; onClose: () => void
}) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const rotating = action === 'rotate'
  const title = rotating ? '轮换应用密钥' : '删除应用'

  async function confirm() {
    if (pending) return
    setPending(true)
    setError('')
    try {
      if (rotating) {
        onDone(await api.rotateApplicationKey(token, application.appId))
      } else {
        await api.deleteApplication(token, application.appId)
        onDone()
      }
    } catch (cause) {
      setError(errorMessage(cause, '操作暂时无法完成，请重试。'))
    } finally {
      setPending(false)
    }
  }

  return (
    <Modal title={title} onClose={() => { if (!pending) onClose() }}>
      <h2>{title}</h2>
      <p className="modal-lead integration-confirm-copy">
        {rotating
          ? <>轮换后，「{application.name}」的旧 AppKey 会立即失效。请更新调用方保存的密钥。</>
          : <>删除「{application.name}」会撤销它的接口访问权限，现有调用将失败。</>}
      </p>
      {error && <p className="integration-error integration-modal-message" role="alert"><CircleAlert size={17} aria-hidden="true" />{error}</p>}
      <div className="modal-actions integration-modal-message">
        <button type="button" autoFocus className="button secondary" disabled={pending} onClick={onClose}>取消</button>
        <button type="button" className={`button ${rotating ? 'primary' : 'destructive'}`} disabled={pending} onClick={() => void confirm()}>
          {pending && <LoaderCircle size={16} className="spin" aria-hidden="true" />}{rotating ? '确认轮换' : '确认删除'}
        </button>
      </div>
    </Modal>
  )
}

function ApplicationCredential({ credential, notify, onClose }: {
  credential: ApplicationCredentialResponse; notify: (message: string) => void; onClose: () => void
}) {
  return (
    <Modal title="应用凭据" wide onClose={onClose}>
      <h2>应用凭据</h2>
      <p className="modal-lead">请复制并安全保存「{credential.application.name}」的 AppKey。关闭后无法再次查看此密钥。</p>
      <dl className="integration-credentials">
        <div><dt>App ID</dt><dd><code>{credential.application.appId}</code><CopyValue label="App ID" value={credential.application.appId} notify={notify} /></dd></div>
        <div><dt>AppKey</dt><dd><code>{credential.appKey}</code><CopyValue label="AppKey" value={credential.appKey} notify={notify} /></dd></div>
      </dl>
      <div className="modal-actions"><button type="button" className="button primary" onClick={onClose}>完成</button></div>
    </Modal>
  )
}
