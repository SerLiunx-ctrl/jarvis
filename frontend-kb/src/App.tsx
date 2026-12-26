import { useEffect, useRef, useState, type ReactNode } from 'react'
import {
  Activity, ArrowDownRight, ArrowRight, ArrowUpRight, BookOpen, ChartNoAxesColumnIncreasing, ChevronDown, ChevronLeft, ChevronRight,
  CircleCheck, FileCode2, FileText, Files, FolderOpen, Gauge, Layers3, LibraryBig, LoaderCircle, LogOut, Menu, Workflow,
  Plus, RefreshCw, Search, Settings2, Trash2, Upload, X,
} from 'lucide-react'
import { api, ApiError } from './api'
import type {
  AccountResponse, KnowledgeBaseFilterOptions, KnowledgeBaseRequest, KnowledgeBaseResponse, KnowledgeBaseSummary,
  KnowledgeDocumentResponse, PageResult, TokenResponse,
} from './api'
import { Appearance } from './components/Appearance'
import { ApplicationsPanel } from './components/ApplicationsPanel'
import { AuthPage, LibraryEditor, Modal } from './components/Dialogs'
import { DocumentsPanel } from './components/DocumentsPanel'
import { DocumentLibraryPanel } from './components/DocumentLibraryPanel'
import { PublicSite } from './components/PublicSite'
import { SearchPlayground } from './components/SearchPlayground'
import { SearchMetricsPanel } from './components/SearchMetricsPanel'
import { RouteLink, useLocation } from './navigation'
import type { Navigate } from './navigation'
import { useAccountAppearance } from './useAccountAppearance'

type View = 'overview' | 'metrics' | 'libraries' | 'library' | 'documents' | 'search' | 'applications'
type AuthMode = 'login' | 'register'
type Session = { token: string; account: AccountResponse; expiresAt: number }

const SESSION_KEY = 'jarvis-kb-session'
const PAGE_SIZE = 20
const workspacePaths: Record<View, string> = {
  overview: '/workspace',
  metrics: '/workspace/metrics',
  libraries: '/workspace/libraries',
  library: '/workspace/libraries/detail',
  documents: '/workspace/documents',
  search: '/workspace/search',
  applications: '/workspace/applications',
}
const navItems = [
  { id: 'search', name: '游乐场', icon: Search },
  { id: 'overview', name: '概览', icon: Gauge },
  { id: 'metrics', name: '数据看板', icon: ChartNoAxesColumnIncreasing },
  { id: 'libraries', name: '知识库', icon: LibraryBig },
  { id: 'applications', name: '应用管理', icon: Workflow },
  { id: 'documents', name: '所有文档', icon: Files },
] as const
const statuses = {
  READY: '已就绪', PROCESSING: '索引中', PENDING: '待索引', FAILED: '失败',
}
const shortDate = new Intl.DateTimeFormat('zh-CN', { month: 'numeric', day: 'numeric' })
const modifiedDate = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })

function readSession(): Session | null {
  try {
    const value = JSON.parse(sessionStorage.getItem(SESSION_KEY) ?? 'null') as Session | null
    return value?.token && value.account?.username && value.expiresAt > Date.now() ? value : null
  } catch {
    return null
  }
}

function explain(error: unknown) {
  return error instanceof Error ? error.message : '请求失败，请重试'
}

function workspaceView(pathname: string): View | undefined {
  return (Object.keys(workspacePaths) as View[]).find(view => workspacePaths[view] === pathname)
}

function requestedWorkspacePath(search: string) {
  const next = new URLSearchParams(search).get('next')
  if (!next?.startsWith('/')) return workspacePaths.overview
  try {
    const url = new URL(next, window.location.origin)
    if (url.origin === window.location.origin && workspaceView(url.pathname)) return url.pathname + url.search
  } catch { /* 无效的返回地址使用概览页。 */ }
  return workspacePaths.overview
}

function authPath(mode: AuthMode, next?: string) {
  return '/' + mode + (next ? '?' + new URLSearchParams({ next }) : '')
}

export default function App() {
  const { pathname, search, navigate } = useLocation()
  const [session, setSession] = useState(readSession)
  const [verifiedToken, setVerifiedToken] = useState<string | null>(null)
  const [notice, setNotice] = useState('')
  const [authNotice, setAuthNotice] = useState('')
  const token = session?.token ?? null
  const appearance = useAccountAppearance(token)
  const appearanceControl = <Appearance {...appearance} />
  const view = workspaceView(pathname)
  const isAuthPage = pathname === '/login' || pathname === '/register'
  const mode = pathname === '/register' ? 'register' : 'login'
  const next = requestedWorkspacePath(search)
  const needsVerification = view !== undefined && verifiedToken !== token

  useEffect(() => {
    if (view && !session) navigate(authPath('login', workspacePaths[view] + search), true)
    else if (isAuthPage && session) navigate(next, true)
  }, [view, isAuthPage, next, search, session, navigate])

  useEffect(() => {
    const title = view === 'library' ? '知识库详情' : view ? navItems.find(item => item.id === view)?.name
      : pathname === '/docs' ? '接口文档' : pathname === '/login' ? '登录' : pathname === '/register' ? '注册' : '知识库广场'
    document.title = `${title} · Jarvis`
  }, [view, pathname])

  useEffect(() => {
    if (!notice) return
    const timeout = window.setTimeout(() => setNotice(''), 4500)
    return () => window.clearTimeout(timeout)
  }, [notice])

  useEffect(() => {
    if (!token || !session) return
    let current = true
    const leave = (message: string) => {
      if (!current) return
      current = false
      sessionStorage.removeItem(SESSION_KEY)
      setSession(null)
      setVerifiedToken(null)
      setNotice('')
      setAuthNotice(message)
    }
    const expire = () => leave('登录已过期，请重新登录。')
    const listener = (event: Event) => {
      if ((event as CustomEvent<string>).detail === token) expire()
    }
    window.addEventListener('jarvis:session-expired', listener)
    const timeout = window.setTimeout(expire, Math.max(0, session.expiresAt - Date.now()))
    if (needsVerification) {
      void api.me(token).then(() => {
        if (current) setVerifiedToken(token)
      }).catch((error: unknown) => {
        if (error instanceof ApiError && error.status === 401) expire()
        else leave('无法验证上次登录，请稍后重新登录。')
      })
    }
    return () => {
      current = false
      window.removeEventListener('jarvis:session-expired', listener)
      window.clearTimeout(timeout)
    }
  }, [token, session, needsVerification])

  function signIn(response: TokenResponse, account: AccountResponse) {
    const value = { token: response.accessToken, account, expiresAt: Date.now() + response.expiresIn * 1000 }
    sessionStorage.setItem(SESSION_KEY, JSON.stringify(value))
    setSession(value)
    setVerifiedToken(response.accessToken)
    setAuthNotice('')
    setNotice('登录成功')
    if (['/login', '/register'].includes(window.location.pathname.replace(/\/+$/, ''))) {
      navigate(requestedWorkspacePath(window.location.search), true)
    }
  }

  async function signOut() {
    if (!token) return
    try {
      await api.logout(token)
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) {
        setNotice(explain(error))
        return
      }
    }
    sessionStorage.removeItem(SESSION_KEY)
    setSession(null)
    setVerifiedToken(null)
    setNotice('已退出登录')
    setAuthNotice('')
    navigate('/', true)
  }

  function changeAuthMode(nextMode: AuthMode, registrationNotice = '') {
    setAuthNotice(registrationNotice)
    navigate(authPath(nextMode, new URLSearchParams(search).get('next') ? next : undefined), Boolean(registrationNotice))
  }

  return <>
    {view || isAuthPage ? (
      !session ? <AuthPage mode={mode} onModeChange={changeAuthMode} onSuccess={signIn} notice={authNotice}
        appearanceControl={<div className="auth-public-controls">
          <RouteLink href="/" navigate={navigate}>返回首页</RouteLink>
          <RouteLink href="/docs" navigate={navigate}>接口文档</RouteLink>
          {appearanceControl}
        </div>} />
        : !view || needsVerification ? <main className="session-check" aria-busy="true">
          <span className="session-check-icon"><Layers3 size={25} /></span>
          <p role="status"><LoaderCircle size={16} className="spin" /> 正在确认登录状态</p>
        </main>
        : <Workspace key={session.token} session={session} appearanceControl={appearanceControl}
          view={view} routeSearch={search} onNavigate={navigate} onLogout={signOut} notify={setNotice} />
    ) : <PublicSite page={pathname === '/docs' ? 'docs' : 'home'} signedIn={Boolean(session)}
      appearanceControl={appearanceControl} navigate={navigate} />}
    {notice && <div className="toast" role="status"><CircleCheck size={18} /><span>{notice}</span>
      <button className="icon-button" onClick={() => setNotice('')} aria-label="关闭提示"><X size={16} /></button></div>}
  </>
}

function Workspace({ session, appearanceControl, view, routeSearch, onNavigate, onLogout, notify }: {
  session: Session
  appearanceControl: ReactNode
  view: View
  routeSearch: string
  onNavigate: Navigate
  onLogout: () => Promise<void>
  notify: (message: string) => void
}) {
  const token = session.token
  const route = new URLSearchParams(routeSearch)
  const activeId = view === 'library' ? route.get('knowledgeBaseId') : null
  const [libraries, setLibraries] = useState<KnowledgeBaseSummary[]>([])
  const [total, setTotal] = useState(0)
  const [loadError, setLoadError] = useState('')
  const [loading, setLoading] = useState(true)
  const [reloadKey, setReloadKey] = useState(0)
  const [activeDetail, setActiveDetail] = useState<KnowledgeBaseResponse | null>(null)
  const [detailError, setDetailError] = useState('')
  const [recentDocuments, setRecentDocuments] = useState<KnowledgeDocumentResponse[]>([])
  const [editor, setEditor] = useState<KnowledgeBaseResponse | 'new' | null>(null)
  const [deleting, setDeleting] = useState<KnowledgeBaseResponse | null>(null)
  const [deletePending, setDeletePending] = useState(false)
  const [deleteError, setDeleteError] = useState('')
  const [quickOpen, setQuickOpen] = useState(false)
  const [filter, setFilter] = useState('')
  const [quickResults, setQuickResults] = useState<KnowledgeBaseSummary[]>([])
  const [quickError, setQuickError] = useState('')
  const [quickPending, setQuickPending] = useState(false)
  const [uploadRequest, setUploadRequest] = useState(0)
  const [mobileNav, setMobileNav] = useState(false)
  const [accountOpen, setAccountOpen] = useState(false)
  const accountMenu = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (view !== 'overview') return
    let current = true
    setLoading(true)
    setLoadError('')
    void api.listKnowledgeBases(token, { page: 1, size: PAGE_SIZE }).then(result => {
      if (!current) return
      setLibraries(result.records)
      setTotal(result.total)
    }).catch(error => { if (current) setLoadError(explain(error)) })
      .finally(() => { if (current) setLoading(false) })
    return () => { current = false }
  }, [token, view, reloadKey])

  useEffect(() => {
    if (!activeId) return
    let current = true
    setDetailError('')
    void api.getKnowledgeBase(token, activeId).then(result => {
      if (current) setActiveDetail(result)
    }).catch(error => {
      if (current) { setActiveDetail(null); setDetailError(explain(error)) }
    })
    return () => { current = false }
  }, [activeId, token, reloadKey])

  useEffect(() => {
    if (view !== 'overview') return
    let current = true
    const load = async () => {
      const data = await Promise.allSettled(libraries.filter(library => library.documentCount > 0)
        .map(library => api.listDocuments(token, library.id, { page: 1, size: 5 })))
      if (current) setRecentDocuments(data.flatMap(result => result.status === 'fulfilled' ? result.value.records : [])
        .sort((left, right) => Date.parse(right.createdAt) - Date.parse(left.createdAt)))
    }
    void load()
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void load()
    }, 8000)
    return () => { current = false; window.clearInterval(timer) }
  }, [token, libraries, view])

  useEffect(() => {
    if (!quickOpen) return
    let current = true
    setQuickPending(true)
    setQuickError('')
    const delay = window.setTimeout(() => {
      void api.listKnowledgeBases(token, { size: PAGE_SIZE, name: filter.trim() || undefined }).then(result => {
        if (current) setQuickResults(result.records)
      }).catch(error => { if (current) setQuickError(explain(error)) })
        .finally(() => { if (current) setQuickPending(false) })
    }, 180)
    return () => { current = false; window.clearTimeout(delay) }
  }, [token, quickOpen, filter])

  useEffect(() => {
    const keydown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        setQuickOpen(true)
        setFilter('')
      }
      if (event.key === 'Escape') { setAccountOpen(false); setMobileNav(false) }
    }
    const outside = (event: PointerEvent) => {
      if (event.target instanceof Node && !accountMenu.current?.contains(event.target)) setAccountOpen(false)
    }
    window.addEventListener('keydown', keydown)
    window.addEventListener('pointerdown', outside)
    return () => {
      window.removeEventListener('keydown', keydown)
      window.removeEventListener('pointerdown', outside)
    }
  }, [])

  const activeLibrary = activeDetail?.id === activeId ? activeDetail : null
  const documentId = route.get('documentId')
  const chunkIndex = route.has('chunkIndex') ? Number(route.get('chunkIndex')) : undefined
  const documentTotal = libraries.reduce((sum, row) => sum + row.documentCount, 0)

  function navigate(destination: View) {
    onNavigate(workspacePaths[destination])
    setMobileNav(false)
  }

  function openLibrary(id: string, document?: string, index?: number, replace = false) {
    const query = new URLSearchParams({ knowledgeBaseId: id })
    if (document) query.set('documentId', document)
    if (index !== undefined) query.set('chunkIndex', String(index))
    onNavigate(`${workspacePaths.library}?${query}`, replace)
    setMobileNav(false)
  }

  function openDocument(libraryId: string, id: string, index?: number) {
    openLibrary(libraryId, id, index)
  }

  function createLibrary() {
    setEditor('new')
  }

  function startUpload() {
    navigate('documents')
    setUploadRequest(previous => previous + 1)
  }

  async function saveLibrary(request: KnowledgeBaseRequest, enabled?: boolean) {
    if (!editor) return
    const saved = editor === 'new' ? await api.createKnowledgeBase(token, request)
      : await api.updateKnowledgeBase(token, { ...request, knowledgeBaseId: editor.id, enabled })
    if (editor === 'new') { setActiveDetail(saved); openLibrary(saved.id) }
    else {
      if (activeId === saved.id) setActiveDetail(saved)
      setLibraries(current => current.map(library => library.id === saved.id ? { ...library, ...saved } : library))
    }
    setEditor(null)
    setReloadKey(value => value + 1)
    notify(editor === 'new' ? '知识库已创建' : '知识库设置已保存')
  }

  async function confirmDelete() {
    if (!deleting) return
    setDeletePending(true)
    setDeleteError('')
    try {
      await api.deleteKnowledgeBase(token, deleting.id)
      setLibraries(current => current.filter(library => library.id !== deleting.id))
      if (activeId === deleting.id) navigate('libraries')
      setDeleting(null)
      setReloadKey(value => value + 1)
      notify('知识库已删除')
    } catch (error) {
      setDeleteError(explain(error))
    } finally {
      setDeletePending(false)
    }
  }

  function showDelete(library: KnowledgeBaseResponse) {
    setDeleteError('')
    setDeleting(library)
  }

  const libraryCards = (collection: KnowledgeBaseSummary[], showCreate = true) => <div className="library-grid">
    {collection.map((library, index) => <article className="library-card" key={library.id}>
      <div className="library-card-top">
        <div className={'folder-icon tone-' + (index % 4)}><FolderOpen size={21} /></div>
        <button className="icon-button card-settings" title="编辑知识库" aria-label={'编辑 ' + library.name}
          onClick={() => setEditor(library)}><Settings2 size={17} /></button>
      </div>
      <button className="library-link" onClick={() => openLibrary(library.id)}>
        <strong>{library.name}</strong>
        <span>{library.embeddingModel}</span>
      </button>
      <div className="library-card-meta">
        <span>关联应用</span>
        <div className="library-card-apps">{library.applications.length === 0 ? <span>暂无</span> : library.applications.map(app => (
          <RouteLink key={app.appId} className="library-app-link" href={`${workspacePaths.applications}?${new URLSearchParams({ appId: app.appId })}`}
            navigate={onNavigate} title={app.enabled ? `管理 ${app.name}` : `管理 ${app.name}（已停用）`}>{app.name}</RouteLink>
        ))}</div>
      </div>
      <div className="library-card-footer">
        <span><FileText size={14} />{library.documentCount} 份文档</span>
        <span>{library.enabled ? '对应用开放' : '对应用关闭'}</span>
        <time dateTime={library.updatedAt}>更新于 {modifiedDate.format(new Date(library.updatedAt))}</time>
      </div>
    </article>)}
    {showCreate && <button className="new-card" onClick={createLibrary}><span><Plus size={22} /></span><strong>新建知识库</strong></button>}
  </div>

  const navView = view === 'library' ? 'libraries' : view
  const selectedView = view === 'library' ? activeLibrary?.name ?? '知识库详情' : navItems.find(item => item.id === view)?.name

  return <div className="workspace-shell">
    {mobileNav && <button className="mobile-scrim" aria-label="关闭导航" onClick={() => setMobileNav(false)} />}
    <aside className={'sidebar' + (mobileNav ? ' sidebar-open' : '')}>
      <button className="brand" onClick={() => navigate('overview')} aria-label="Jarvis 知识库工作台">
        <span className="brand-icon"><Layers3 size={23} strokeWidth={2.15} /></span>
        <span><strong>Jarvis<span className="brand-dot">.</span></strong><small>知识库工作台</small></span>
      </button>
      <div className="rail-section">
        <p className="rail-label">常规</p>
        <nav aria-label="知识库导航">
          {navItems.map(item => <button key={item.id} className={'nav-button' + (navView === item.id ? ' nav-active' : '')}
            aria-current={navView === item.id ? 'page' : undefined} onClick={() => navigate(item.id)}>
            <item.icon size={18} strokeWidth={1.8} /><span>{item.name}</span>
            {navView === item.id && <span className="nav-indicator" />}
          </button>)}
        </nav>
      </div>
      <div className="sidebar-bottom">
        <a href="/docs" className="nav-button workspace-docs-link" target="_blank" rel="noreferrer" aria-label="接口文档（在新标签页打开）">
          <FileCode2 size={18} strokeWidth={1.8} /><span>接口文档</span><ArrowUpRight size={14} aria-hidden="true" />
        </a>
      </div>
    </aside>

    <div className="main-shell">
      <header className="topbar">
        <div className="breadcrumbs">
          <button className="icon-button mobile-menu" aria-label="打开导航" onClick={() => setMobileNav(true)}><Menu size={22} /></button>
          <span>知识库</span><ChevronRight size={15} /><strong>{selectedView}</strong>
        </div>
        <div className="topbar-actions">
          <button className="quick-search" onClick={() => { setFilter(''); setQuickOpen(true) }} aria-label="查找知识库">
            <Search size={17} /><span>查找知识库</span><kbd>Ctrl K</kbd>
          </button>
          {appearanceControl}
          <div className="topbar-divider" />
          <div className="account-area" ref={accountMenu}>
            <button className="account-button" aria-label="账号操作" aria-expanded={accountOpen}
                onClick={() => setAccountOpen(!accountOpen)}><span className="avatar">{session.account.username.slice(0, 1).toUpperCase()}</span>
                <ChevronDown size={15} /></button>
                {accountOpen && <div className="account-menu"><strong>{session.account.username}</strong>
                  <button onClick={() => { setAccountOpen(false); void onLogout() }}><LogOut size={16} />退出登录</button></div>}
          </div>
        </div>
      </header>

      <main className="content" id="main-content">
        {view === 'overview' && loadError && <div className="notice error-notice" role="alert"><span>{loadError}</span>
          <button className="text-button" onClick={() => setReloadKey(value => value + 1)}><RefreshCw size={14} /> 重试</button></div>}

        {view === 'applications' && <div className="view-enter"><ApplicationsPanel token={token} notify={notify}
          focusAppId={route.get('appId')} onFocusAppClose={() => onNavigate(workspacePaths.applications, true)} /></div>}
        {view === 'overview' && <div className="view-enter" key="overview">
          <section className="hero" aria-label="知识库概览">
            <div className="hero-copy">
              <h1>概览</h1>
            </div>
            <div className="hero-actions">
              <button className="button primary" onClick={createLibrary}><Plus size={18} /> 新建知识库</button>
              <button className="button secondary" onClick={startUpload}><Upload size={17} /> 上传文档</button>
            </div>
          </section>
          <section className="stats-grid" aria-label="工作区统计">
            <Stat icon={LibraryBig} label="知识库" value={total} detail="工作区知识库" tone="0" loading={loading} />
            <Stat icon={Files} label="文档引用" value={documentTotal} detail={total > libraries.length ? '最近修改的知识库' : '各知识库文档引用总数'} tone="1"
              loading={loading} />
            <Stat icon={CircleCheck} label="已发布索引" value={recentDocuments.filter(doc => doc.indexedAt !== null).length}
              detail="近期文档中已有切片" tone="2" loading={loading} />
            <Stat icon={Activity} label="待处理" value={recentDocuments.filter(doc => doc.status === 'PENDING' || doc.status === 'PROCESSING').length}
              detail="近期文档中待索引" tone="3" loading={loading} />
          </section>

          <div className="overview-grid">
            <section>
              <div className="section-heading"><div><h2>知识库</h2><p>打开知识库，管理文档和索引。</p></div>
                <button className="text-button" onClick={() => navigate('libraries')}>全部知识库 <ArrowRight size={16} /></button>
              </div>
              {libraryCards(libraries.slice(0, 3))}
            </section>
            <section className="recent-section">
              <div className="section-heading"><div><h2>最近文档</h2><p>按上传时间显示</p></div>
                <button className="icon-button recent-arrow" aria-label="打开所有文档" onClick={() => navigate('documents')}><ArrowUpRight size={18} /></button></div>
              <RecentDocuments documents={recentDocuments.slice(0, 4)} onOpen={doc => openDocument(doc.knowledgeBaseId, doc.id)} />
            </section>
          </div>
        </div>}

        {view === 'metrics' && <div className="view-enter" key="metrics">
          <div className="page-heading"><div><h1>数据看板</h1></div></div>
          <SearchMetricsPanel token={token} />
        </div>}
        {view === 'libraries' && <LibrariesView key="libraries" token={token} reloadKey={reloadKey}
          onCreate={createLibrary} renderCards={libraryCards} />}

        {view === 'documents' && <div className="view-enter"><DocumentLibraryPanel token={token} notify={notify}
          onOpenKnowledgeBase={openLibrary} uploadRequest={uploadRequest} onUploadRequestHandled={() => setUploadRequest(0)}
          onDocumentsChange={() => setReloadKey(value => value + 1)} /></div>}
        {view === 'search' && <div className="view-enter">
          <div className="page-heading"><div><h1>游乐场</h1><p>勾选知识库，查看检索命中的切片及其来源。</p></div></div>
          <SearchPlayground token={token} initialKnowledgeBaseId={route.get('knowledgeBaseId') ?? undefined} onOpenDocument={openDocument} />
        </div>}
        {view === 'library' && <div className="view-enter" key={activeId}>
          <div className="page-heading">
            <div><RouteLink className="text-button" href={workspacePaths.libraries} navigate={onNavigate}><ChevronLeft size={15} />返回知识库列表</RouteLink>
              <h1>{activeLibrary?.name ?? '知识库详情'}</h1></div>
            {activeLibrary && <div className="page-actions">
              <RouteLink className="button secondary" href={`${workspacePaths.search}?${new URLSearchParams({ knowledgeBaseId: activeLibrary.id })}`}
                navigate={onNavigate}><Search size={16} />检索此库</RouteLink>
              <button className="icon-button panel-action" aria-label="知识库设置" title="知识库设置"
                onClick={() => setEditor(activeLibrary)}><Settings2 size={19} /></button>
              <button className="icon-button panel-action danger-icon" aria-label="删除知识库" title="删除知识库"
                onClick={() => showDelete(activeLibrary)}><Trash2 size={18} /></button>
            </div>}
          </div>
          {!activeId || detailError ? <div className="empty-card" role="alert"><BookOpen size={24} /><h2>{activeId ? detailError : '请选择知识库'}</h2></div>
            : activeLibrary ? <>
              <LibraryDetails library={activeLibrary} />
              <DocumentsPanel token={token} knowledgeBaseId={activeLibrary.id}
                selectedDocumentId={documentId} onSelectDocument={id => openLibrary(activeLibrary.id, id ?? undefined, undefined, true)}
                initialChunkIndex={chunkIndex !== undefined && Number.isInteger(chunkIndex) && chunkIndex >= 0 ? chunkIndex : undefined}
                onDocumentsChange={() => setReloadKey(value => value + 1)} />
            </>
            : <p role="status">正在读取知识库…</p>}
        </div>}
      </main>
    </div>

    {editor && <LibraryEditor token={token} library={editor === 'new' ? undefined : editor} onSave={saveLibrary} onClose={() => setEditor(null)} />}
    {deleting && <Modal title="删除知识库" onClose={() => { if (!deletePending) setDeleting(null) }}>
      <h2>删除知识库</h2><p className="modal-lead">将删除「{deleting.name}」及其文档引用和切片。原文件仍可在「所有文档」中使用。</p>
      {deleteError && <p className="form-error" role="alert">{deleteError}</p>}
      <div className="modal-actions"><button className="button secondary" disabled={deletePending} onClick={() => setDeleting(null)}>取消</button>
        <button className="button destructive" disabled={deletePending} onClick={() => void confirmDelete()}>{deletePending ? '删除中…' : '确认删除'}</button></div>
    </Modal>}
    {quickOpen && <Modal title="查找知识库" onClose={() => setQuickOpen(false)} wide>
      <h2>查找知识库</h2>
      <div className="quick-input"><Search size={18} /><input autoFocus aria-label="输入知识库名称" value={filter}
        onChange={event => setFilter(event.target.value)} placeholder="输入知识库名称" /></div>
      <div className="quick-results">
        {quickPending ? <p role="status">正在查找知识库…</p> : quickError ? <p role="alert">{quickError}</p>
          : quickResults.map(library => <button key={library.id} onClick={() => { openLibrary(library.id); setQuickOpen(false) }}>
          <FolderOpen size={17} />{library.name}<ArrowDownRight size={16} /></button>)}
        {!quickPending && !quickError && !quickResults.length && <p>没有匹配的知识库。</p>}
      </div>
    </Modal>}
  </div>
}

function LibrariesView({ token, reloadKey, onCreate, renderCards }: {
  token: string
  reloadKey: number
  onCreate: () => void
  renderCards: (libraries: KnowledgeBaseSummary[], showCreate: boolean) => ReactNode
}) {
  const [result, setResult] = useState<PageResult<KnowledgeBaseSummary> | null>(null)
  const [options, setOptions] = useState<KnowledgeBaseFilterOptions | null>(null)
  const [optionsError, setOptionsError] = useState('')
  const [optionsRetry, setOptionsRetry] = useState(0)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [retry, setRetry] = useState(0)
  const [page, setPage] = useState(1)
  const [nameInput, setNameInput] = useState('')
  const [name, setName] = useState('')
  const [model, setModel] = useState('')
  const [appId, setAppId] = useState('')

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    void api.listKnowledgeBases(token, {
      page, size: PAGE_SIZE, name: name || undefined, embeddingModel: model || undefined,
      appId: appId && appId !== 'unbound' ? appId : undefined,
      bound: appId === 'unbound' ? false : undefined,
    }).then(response => {
      if (!active) return
      const lastPage = Math.max(1, Math.ceil(response.total / response.size))
      if (response.page > lastPage) setPage(lastPage)
      else setResult(response)
    })
      .catch(cause => { if (active) setError(explain(cause)) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false }
  }, [token, page, name, model, appId, reloadKey, retry])

  useEffect(() => {
    let active = true
    setOptionsError('')
    void api.knowledgeBaseFilterOptions(token)
      .then(response => { if (active) setOptions(response) })
      .catch(cause => { if (active) setOptionsError(explain(cause)) })
    return () => { active = false }
  }, [token, reloadKey, optionsRetry])

  const models = options?.embeddingModels ?? []
  const applications = options?.applications ?? []
  const filtered = Boolean(name || model || appId)
  const total = result?.total ?? 0
  const pageCount = Math.max(1, Math.ceil(total / PAGE_SIZE))

  return <div className="view-enter" aria-busy={loading}>
    <div className="page-heading">
      <div><h1>知识库</h1><p>{loading ? '正在读取知识库…' : error ? '读取失败' : `共 ${total} 个知识库`}</p></div>
      <button className="button primary" onClick={onCreate}><Plus size={18} /> 新建知识库</button>
    </div>
    <form className="library-search" role="search" aria-label="筛选知识库" onSubmit={event => {
      event.preventDefault()
      setName(nameInput.trim())
      setPage(1)
    }}>
      <label className="quick-input"><Search size={17} aria-hidden="true" /><input type="search" aria-label="搜索知识库名称"
        value={nameInput} onChange={event => setNameInput(event.target.value)} placeholder="按名称搜索知识库" /></label>
      <label className="filter-field">切片模型
        <select value={model} disabled={!options} onChange={event => { setModel(event.target.value); setPage(1) }}>
          <option value="">全部模型</option>
          {model && !models.includes(model) && <option value={model}>{model}</option>}
          {models.map(option => <option key={option} value={option}>{option}</option>)}
        </select>
      </label>
      <label className="filter-field">绑定应用
        <select value={appId} onChange={event => { setAppId(event.target.value); setPage(1) }}>
          <option value="">全部应用</option>
          <option value="unbound">未绑定应用</option>
          {appId && appId !== 'unbound' && !applications.some(app => app.appId === appId) &&
            <option value={appId}>原选应用</option>}
          {applications.map(app => <option key={app.appId} value={app.appId}>{app.name}{app.enabled ? '' : '（已停用）'}</option>)}
        </select>
      </label>
      <button className="button secondary" type="submit">搜索</button>
      {(filtered || nameInput) && <button className="text-button" type="button" onClick={() => {
        setNameInput(''); setName(''); setModel(''); setAppId(''); setPage(1)
      }}>清除筛选</button>}
    </form>
    {optionsError && <div className="notice error-notice" role="alert"><span>读取筛选选项失败 · {optionsError}</span>
      <button className="text-button" onClick={() => setOptionsRetry(value => value + 1)}><RefreshCw size={14} /> 重试</button></div>}
    {error ? <div className="notice error-notice" role="alert"><span>{error}</span>
      <button className="text-button" onClick={() => setRetry(value => value + 1)}><RefreshCw size={14} /> 重试</button></div>
      : !loading && result && <>
        {filtered && result.records.length === 0 ? <div className="empty-card"><Search size={24} /><h2>未找到匹配的知识库</h2></div>
          : renderCards(result.records, !filtered)}
        {pageCount > 1 && <div className="pagination"><span>第 {result.page} / {pageCount} 页</span>
          <button className="icon-button" aria-label="上一页" disabled={result.page <= 1}
            onClick={() => setPage(result.page - 1)}><ChevronLeft size={20} /></button>
          <button className="icon-button" aria-label="下一页" disabled={result.page >= pageCount}
            onClick={() => setPage(result.page + 1)}><ChevronRight size={20} /></button>
        </div>}
      </>}
  </div>
}

function LibraryDetails({ library }: { library: KnowledgeBaseResponse }) {
  return <section className="library-details" aria-labelledby="library-details-title">
    <header><h2 id="library-details-title">知识库详情</h2>
      <span className={'status-pill ' + (library.enabled ? 'status-ready' : 'status-pending')}>
        {library.enabled ? '对应用开放' : '对应用关闭'}
      </span>
    </header>
    <dl>
      <div><dt>向量模型</dt><dd>{library.embeddingModel}</dd></div>
      <div><dt>模型供应商</dt><dd>{library.embeddingProvider === 'ollama' ? 'Ollama' : 'OpenAI 兼容'}</dd></div>
      <div><dt>向量维度</dt><dd>{library.embeddingDimensions}</dd></div>
      <div><dt>切片长度</dt><dd>{library.chunkSizeCharacters} 字符</dd></div>
      <div><dt>切片重叠</dt><dd>{library.chunkOverlapCharacters} 字符</dd></div>
      <div><dt>创建时间</dt><dd><time dateTime={library.createdAt}>{modifiedDate.format(new Date(library.createdAt))}</time></dd></div>
      <div><dt>最近更新</dt><dd><time dateTime={library.updatedAt}>{modifiedDate.format(new Date(library.updatedAt))}</time></dd></div>
      <div className="library-details-id"><dt>知识库 ID</dt><dd><code>{library.id}</code></dd></div>
    </dl>
  </section>
}

function Stat({ icon: Icon, label, value, detail, tone, loading }: {
  icon: typeof Search; label: string; value: number; detail: string; tone: string; loading: boolean
}) {
  return <article className="stat-card">
    <div className="stat-text"><span>{label}</span><strong>{loading ? '—' : value.toLocaleString('zh-CN')}</strong><small>{detail}</small></div>
    <span className={'stat-icon tone-' + tone}><Icon size={21} strokeWidth={1.8} /></span>
  </article>
}

function RecentDocuments({ documents, onOpen }: { documents: KnowledgeDocumentResponse[]; onOpen: (document: KnowledgeDocumentResponse) => void }) {
  return <div className="recent-card">
    {documents.map(doc => <button className="recent-row" key={doc.id} onClick={() => onOpen(doc)}>
      <span className={'recent-file ' + (doc.format === 'DOCX' || doc.format === 'DOC' ? 'file-word' : 'file-text')}><FileText size={17} /></span>
      <span className="recent-info"><strong title={doc.fileName}>{doc.fileName}</strong>
        <small>{doc.format === 'MARKDOWN' ? 'Markdown' : doc.format} · {shortDate.format(new Date(doc.createdAt))}</small></span>
      <span className={'status-pill status-' + doc.status.toLowerCase()}>{statuses[doc.status] ?? doc.status}</span>
    </button>)}
    {documents.length === 0 && <div className="recent-empty"><FileText size={24} /><span>暂无上传文档</span></div>}
  </div>
}
