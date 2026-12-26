import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { ArrowRight, CircleAlert, Eye, EyeOff, Info, LoaderCircle, LockKeyhole, UserRound, X } from 'lucide-react'
import { BrandLogo } from './BrandLogo'
import { api, ApiError } from '../api'
import type { AccountResponse, EmbeddingProvider, KnowledgeBaseRequest, KnowledgeBaseResponse, TokenResponse } from '../api'
import { FilePicker } from './FilePicker'
import { EmbeddingChoice } from './ModelChoices'
import { useCan } from '../access'
import { ProcessingTemplates, type ProcessingRules } from './ProcessingTemplates'
import './AuthPage.css'

export function Modal({ children, title, onClose, wide = false }: {
  children: ReactNode
  title: string
  onClose: () => void
  wide?: boolean
}) {
  const element = useRef<HTMLDialogElement>(null)

  useEffect(() => {
    const dialog = element.current
    dialog?.showModal()
    return () => dialog?.close()
  }, [])

  return <dialog ref={element} aria-label={title} className={'modal' + (wide ? ' modal-wide' : '')}
    onCancel={event => { event.preventDefault(); onClose() }}
    onClick={event => { if (event.target === event.currentTarget) onClose() }}>
    <div className="modal-inner">
      <button className="icon-button modal-close" aria-label="关闭" onClick={onClose}><X size={19} /></button>
      {children}
    </div>
  </dialog>
}

export function AuthPage({ mode, onModeChange, onSuccess, notice, appearanceControl }: {
  mode: 'login' | 'register'
  onModeChange: (mode: 'login' | 'register', notice?: string) => void
  onSuccess: (token: TokenResponse, account: AccountResponse) => void
  notice?: string
  appearanceControl: ReactNode
}) {
  const usernameId = useId()
  const passwordId = useId()
  const errorId = useId()
  const titleId = useId()
  const usernameInput = useRef<HTMLInputElement>(null)
  const passwordInput = useRef<HTMLInputElement>(null)
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [visible, setVisible] = useState(false)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [invalidField, setInvalidField] = useState<'username' | 'password' | null>(null)
  const isRegister = mode === 'register'

  useEffect(() => {
    setPassword('')
    setVisible(false)
    setError('')
    setInvalidField(null)
  }, [mode])

  function clearError() {
    setError('')
    setInvalidField(null)
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (pending) return
    clearError()

    const credentials = { username: username.trim(), password }
    if (!credentials.username || (isRegister && !/^[A-Za-z0-9_]{3,32}$/.test(credentials.username))) {
      setInvalidField('username')
      setError(credentials.username ? '用户名须由 3 至 32 个英文字母、数字或下划线组成。' : '请输入用户名。')
      usernameInput.current?.focus()
      return
    }

    if (!password || (isRegister && (Array.from(password).length < 8 || new TextEncoder().encode(password).length > 72))) {
      setInvalidField('password')
      setError(password ? '密码须至少包含 8 个字符，且最多占用 72 个 UTF-8 字节。' : '请输入密码。')
      passwordInput.current?.focus()
      return
    }

    setPending(true)
    let registeredAccount: AccountResponse | null = null
    try {
      if (isRegister) registeredAccount = await api.register(credentials)
      const token = await api.login(credentials)
      const account = registeredAccount ?? await api.me(token.accessToken)
      onSuccess(token, account)
    } catch (err) {
      if (registeredAccount) {
        onModeChange('login', '账号已创建，请登录。')
      } else {
        setError(err instanceof ApiError ? err.message : '暂时无法完成操作，请稍后重试。')
      }
    } finally {
      setPending(false)
    }
  }

  return (
    <main className="auth-page">
      <div className="auth-page__appearance">{appearanceControl}</div>
      <aside className="auth-page__visual" aria-label="Jarvis 知识库工作台">
        <div className="auth-page__brand">
          <BrandLogo />
        </div>
        <div className="auth-page__feature">
          <AuthIllustration />
          <div className="auth-page__feature-copy">
            <p className="auth-page__feature-title">把文档变成可检索的知识</p>
            <p>管理你的知识库，每次检索都能追溯到原文。</p>
          </div>
        </div>
      </aside>

      <section className="auth-page__panel" aria-labelledby={titleId}>
        <div className="auth-page__content">
          <header className="auth-page__heading">
            <h1 id={titleId}>{isRegister ? '创建 Jarvis 账号' : '登录 Jarvis'}</h1>
            <p>{isRegister ? '注册后即可创建自己的知识库。' : '使用你的账号进入知识库工作台。'}</p>
          </header>

          {notice && (
            <p className="auth-page__message auth-page__message--notice" role="status">
              <Info size={17} aria-hidden="true" />{notice}
            </p>
          )}

          <form className="auth-page__form" onSubmit={submit} noValidate aria-busy={pending}>
            <div className="auth-page__field">
              <label htmlFor={usernameId}>用户名</label>
              <div className="auth-page__input-wrap">
                <UserRound size={17} aria-hidden="true" />
                <input
                  id={usernameId}
                  ref={usernameInput}
                  name="username"
                  autoComplete="username"
                  autoCapitalize="none"
                  spellCheck={false}
                  required
                  disabled={pending}
                  value={username}
                  placeholder={isRegister ? '3 至 32 个英文字母、数字或下划线' : '请输入用户名'}
                  aria-invalid={invalidField === 'username'}
                  aria-describedby={invalidField === 'username' ? errorId : undefined}
                  onChange={event => { setUsername(event.target.value); clearError() }}
                />
              </div>
            </div>
            <div className="auth-page__field">
              <label htmlFor={passwordId}>密码</label>
              <div className="auth-page__input-wrap">
                <LockKeyhole size={17} aria-hidden="true" />
                <input
                  id={passwordId}
                  ref={passwordInput}
                  name="password"
                  autoComplete={isRegister ? 'new-password' : 'current-password'}
                  type={visible ? 'text' : 'password'}
                  required
                  disabled={pending}
                  value={password}
                  placeholder={isRegister ? '至少 8 个字符' : '请输入密码'}
                  aria-invalid={invalidField === 'password'}
                  aria-describedby={invalidField === 'password' ? errorId : undefined}
                  onChange={event => { setPassword(event.target.value); clearError() }}
                />
                <button type="button" className="auth-page__visibility" aria-label={visible ? '隐藏密码' : '显示密码'}
                  disabled={pending} onClick={() => setVisible(!visible)}>
                  {visible ? <EyeOff size={18} aria-hidden="true" /> : <Eye size={18} aria-hidden="true" />}
                </button>
              </div>
            </div>

            {error && (
              <p className="auth-page__message auth-page__message--error" id={errorId} role="alert">
                <CircleAlert size={17} aria-hidden="true" />{error}
              </p>
            )}

            <button className="auth-page__submit" type="submit" disabled={pending}>
              {pending ? (isRegister ? '注册中' : '登录中') : (isRegister ? '注册并登录' : '登录')}
              {pending
                ? <LoaderCircle className="auth-page__spinner" size={17} aria-hidden="true" />
                : <ArrowRight size={17} aria-hidden="true" />}
            </button>
          </form>

          <p className="auth-page__switch">
            {isRegister ? '已有账号？' : '还没有账号？'}
            <button type="button" disabled={pending} onClick={() => onModeChange(isRegister ? 'login' : 'register')}>
              {isRegister ? '去登录' : '立即注册'}</button>
          </p>
        </div>
      </section>
    </main>
  )
}

function AuthIllustration() {
  const pageGradient = useId()
  const coverGradient = useId()

  return (
    <svg className="auth-page__illustration" viewBox="0 0 560 360" fill="none" aria-hidden="true">
      <defs>
        <linearGradient id={pageGradient} x1="133" y1="108" x2="399" y2="263" gradientUnits="userSpaceOnUse">
          <stop stopColor="#fff" />
          <stop offset=".47" stopColor="#dcecff" />
          <stop offset=".52" stopColor="#b7d3ff" />
          <stop offset="1" stopColor="#edf5ff" />
        </linearGradient>
        <linearGradient id={coverGradient} x1="112" y1="145" x2="436" y2="260" gradientUnits="userSpaceOnUse">
          <stop stopColor="var(--auth-accent)" />
          <stop offset="1" stopColor="#86baff" />
        </linearGradient>
      </defs>

      <g stroke="#9bc6ff">
        <ellipse cx="280" cy="189" rx="246" ry="111" transform="rotate(-13 280 189)" opacity=".22" />
        <ellipse cx="280" cy="189" rx="208" ry="92" transform="rotate(-13 280 189)" opacity=".25" />
        <ellipse cx="280" cy="189" rx="172" ry="75" transform="rotate(-13 280 189)" opacity=".21" />
        <path d="M43 210c46 72 290 63 443-42" strokeDasharray="3 9" opacity=".44" />
      </g>
      <circle cx="481" cy="129" r="4" fill="#e2f1ff" />
      <circle cx="82" cy="257" r="3" fill="#aed4ff" />
      <circle cx="183" cy="305" r="2" fill="#b0d0ff" />
      <path d="M405 62v19m-9-9h18M104 126v13m-6-7h13" stroke="#bddaff" strokeLinecap="round" strokeWidth="1.5" />
      <ellipse cx="286" cy="284" rx="154" ry="17" fill="#0b1538" opacity=".46" />

      <g className="auth-page__book" strokeLinejoin="round">
        <path d="M135 141c57-8 105 4 145 28 44-29 101-42 154-30l39 91c-72-12-126 6-193 49-66-41-125-53-195-42z"
          fill="#152f82" stroke="#658df5" strokeWidth="2" />
        <path d="M138 133c52-10 102 5 142 28 43-27 99-40 152-28l37 86c-69-10-126 7-189 48-62-38-123-50-191-40z"
          fill={`url(#${coverGradient})`} stroke="#89b5ff" strokeWidth="2" />
        <path d="M142 130c54-8 99 4 138 29 45-29 100-39 148-28l33 79c-64-9-121 7-181 46-62-35-122-48-183-37z"
          fill="#9ebef7" stroke="#c6dafa" strokeWidth="1.5" />
        <path d="M146 120c49-9 97 3 134 28 44-29 96-42 142-31l35 82c-63-9-121 8-177 47-60-36-121-49-178-38z"
          fill={`url(#${pageGradient})`} stroke="#f1f7ff" strokeWidth="2" />
        <path d="M280 148v98" stroke="#8aace7" strokeWidth="1.4" />
        <path d="M152 145c40-5 75 3 109 20m-118-3c39-5 77 4 112 21m-121-3c36-3 74 5 109 22m-116-5c34-1 61 5 91 16"
          stroke="#86a9e7" strokeWidth="2" strokeLinecap="round" opacity=".7" />
        <path d="M303 167c34-19 73-29 109-27m-104 44c35-19 72-28 109-27m-102 44c32-17 70-27 110-25m-105 42c26-14 53-22 80-25"
          stroke="#86a9e7" strokeWidth="2" strokeLinecap="round" opacity=".7" />
      </g>
      <g transform="translate(328 42) rotate(10)" stroke="#c1ddff" strokeWidth="1.5">
        <rect width="47" height="61" rx="7" fill="#81acfc" fillOpacity=".22" />
        <path d="M12 18h23M12 27h23M12 36h17" strokeLinecap="round" opacity=".77" />
      </g>
    </svg>
  )
}

export function LibraryEditor({ token, library, onSave, onClose }: {
  token: string
  library?: KnowledgeBaseResponse
  onSave: (request: KnowledgeBaseRequest, enabled?: boolean) => Promise<void>
  onClose: () => void
}) {
  const [name, setName] = useState(library?.name ?? '')
  const can = useCan()
  const canLink = can('document:upload') && can('document:read')
  const [provider, setProvider] = useState<EmbeddingProvider | ''>(library?.embeddingProvider ?? '')
  const [model, setModel] = useState(library?.embeddingModel ?? '')
  const [dimensions, setDimensions] = useState(library?.embeddingDimensions.toString() ?? '')
  const [size, setSize] = useState(library?.chunkSizeCharacters.toString() ?? '')
  const [overlap, setOverlap] = useState(library?.chunkOverlapCharacters.toString() ?? '')
  const [enabled, setEnabled] = useState(library?.enabled ?? true)
  const [advanced, setAdvanced] = useState(Boolean(library))
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [fileIds, setFileIds] = useState<string[]>([])
  const [pickingFiles, setPickingFiles] = useState(false)
  const [processing, setProcessing] = useState<ProcessingRules>()
  const title = library ? '编辑知识库' : '新建知识库'

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const normalized = name.trim()
    if (!normalized) { setError('请输入知识库名称'); return }
    if (size !== '' && overlap !== '' && Number(overlap) >= Number(size)) {
      setError('切片重叠长度须小于切片长度')
      return
    }
    setPending(true)
    setError('')
    try {
      await onSave({
        name: normalized, embeddingProvider: provider || undefined, embeddingModel: model.trim() || undefined,
        embeddingDimensions: dimensions === '' ? undefined : Number(dimensions),
        chunkSizeCharacters: size === '' ? undefined : Number(size),
        chunkOverlapCharacters: overlap === '' ? undefined : Number(overlap),
        fileIds: library || !canLink ? undefined : fileIds,
        processing: !library && can('kb:processing') ? processing : undefined,
      }, library ? enabled : undefined)
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败，请重试')
      setPending(false)
    }
  }

  return <Modal title={title} onClose={() => { if (!pending) onClose() }} wide>
    <h2>{title}</h2>
    <p className="modal-lead">{library ? '切片参数适用于后续加入的文档。已有文档的知识库请通过「整库重建」迁移向量模型。' : canLink ? '可引用已上传的文件，创建后会为所选文档建立索引。' : '填写名称并选择索引设置。'}</p>
    <form className="modal-form" onSubmit={submit}>
      <label>知识库名称<input autoFocus required maxLength={100} value={name} placeholder="例如 产品与研发文档"
        onChange={event => setName(event.target.value)} /></label>
      {!library && <ProcessingTemplates token={token} creating onChange={rules=>{
        setProcessing(rules)
        setSize(rules?.chunkSizeCharacters.toString()??'')
        setOverlap(rules?.chunkOverlapCharacters.toString()??'')
        setAdvanced(Boolean(rules))
      }}/>}
      {!library && canLink && <>
        <button type="button" className="advanced-toggle" aria-expanded={pickingFiles} onClick={() => setPickingFiles(value => !value)}>
          {pickingFiles ? '收起文件选择' : '选择已上传文件'}{fileIds.length > 0 && `（已选 ${fileIds.length} 项）`}
        </button>
        {pickingFiles && <FilePicker token={token} selectedIds={fileIds} onChange={setFileIds} disabled={pending} />}
      </>}
      {library && <label className="library-public-toggle">
        <span>对已授权应用开放<small>关闭后，应用会失去该知识库的读写、删除和检索权限。平台内可继续管理和检索。</small></span>
        <input type="checkbox" role="switch" aria-label="对已授权应用开放" checked={enabled}
          onChange={event => setEnabled(event.target.checked)} />
      </label>}
      <button type="button" className="advanced-toggle" aria-expanded={advanced} onClick={() => setAdvanced(!advanced)}>
        {advanced ? '收起索引配置' : '展开索引配置'}
      </button>
      {advanced && <div className="form-grid">
        <EmbeddingChoice token={token} provider={provider} model={model} dimensions={dimensions} onPick={value => {
          setProvider(value.provider); setModel(value.name); setDimensions(String(value.dimensions))
        }} />
        <label>向量供应商<select value={provider} onChange={event => setProvider(event.target.value as EmbeddingProvider | '')}>
          <option value="">使用默认值</option><option value="ollama">Ollama</option>
          <option value="openai-compatible">OpenAI 兼容</option>
        </select></label>
        <label>向量模型<input value={model} onChange={event => setModel(event.target.value)} placeholder="使用默认值" /></label>
        <label>模型维度<input type="number" min={1} max={16000} value={dimensions}
          onChange={event => setDimensions(event.target.value)} placeholder="使用默认值" /></label>
        <label>切片长度<input type="number" min={1} value={size} onChange={event => setSize(event.target.value)}
          placeholder="使用默认值" /></label>
        <label>切片重叠<input type="number" min={0} value={overlap} onChange={event => setOverlap(event.target.value)}
          placeholder="使用默认值" /></label>
      </div>}
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="modal-actions">
        <button type="button" className="button secondary" disabled={pending} onClick={onClose}>取消</button>
        <button className="button primary" disabled={pending}>
          {pending && <LoaderCircle size={16} className="spin" />}{library ? '保存设置' : '创建知识库'}
        </button>
      </div>
    </form>
  </Modal>
}
