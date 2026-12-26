import { lazy, Suspense, useEffect, useRef, useState, type ReactNode } from 'react'
import {
  Bell, Cpu, ListChecks, ContactRound, Activity, ArrowRight, ArrowUpRight, BookOpen, ChartNoAxesColumnIncreasing, ChevronDown, ChevronLeft, ChevronRight,
  CircleCheck, FileCode2, FileText, Files, FolderOpen, Gauge, Layers3, LibraryBig, LoaderCircle, LogOut, Menu, Workflow,
  Plus, RefreshCw, Search, Settings2, Trash2, Upload, X,
  HardDrive, UserRoundCog, UsersRound, ShieldCheck, KeyRound, SlidersHorizontal, MonitorCog, ScrollText, ShieldAlert,
} from 'lucide-react'
import { Finder, Preferences, TrashPanel, WorkTabs } from './components/WorkspaceTools'
import { FlowList, NoticeBell } from './components/FlowPanels'
import { ImportLibrary } from './components/VersionPanel'
import './components/FlowPanels.css'
import { AccessContext, useAccount, useCan, useResource, type AccountAccess } from './access'
import { Feedback, PersonalPanel } from './components/AccountPanels'
import type { AdminView } from './components/AdminPanels'
import { TaskCenter, WorkspaceCharts, space, type Overview, type Task } from './components/WorkspaceReports'
import { clearUploads } from './components/uploadActivity'
import { api, ApiError, request } from './api'
import type {
  AccountResponse, KnowledgeBaseFilterOptions, KnowledgeBaseRequest, KnowledgeBaseResponse, KnowledgeBaseSummary,
  PageResult, TokenResponse,
} from './api'
import { Appearance } from './components/Appearance'
import { BrandLogo } from './components/BrandLogo'
import './components/PublicSite.css'
import { AuthPage, LibraryEditor, Modal } from './components/Dialogs'
import { clearSearchSession, SearchPlayground } from './components/SearchPlayground'
import { RouteLink, useLocation } from './navigation'
import type { Navigate } from './navigation'
import { useAccountAppearance } from './useAccountAppearance'

const LibraryTools = lazy(() => import('./components/LibraryTools').then(module => ({ default: module.LibraryTools })))
const DataSourcesPanel = lazy(() => import('./components/DataSourcesPanel').then(module => ({ default: module.DataSourcesPanel })))
const CollaborationPanel = lazy(() => import('./components/CollaborationPanel').then(module => ({ default: module.CollaborationPanel })))
const PublicLibraryPanel = lazy(() => import('./components/CollaborationPanel').then(module => ({ default: module.PublicLibraryPanel })))
const ModelsPanel = lazy(() => import('./components/ModelsPanel').then(module => ({ default: module.ModelsPanel })))
const DocumentsPanel = lazy(() => import('./components/DocumentsPanel').then(module => ({ default: module.DocumentsPanel })))
const DocumentLibraryPanel = lazy(() => import('./components/DocumentLibraryPanel').then(module => ({ default: module.DocumentLibraryPanel })))
const SearchMetricsPanel = lazy(() => import('./components/SearchMetricsPanel').then(module => ({ default: module.SearchMetricsPanel })))
const PublicSite = lazy(() => import('./components/PublicSite').then(module => ({ default: module.PublicSite })))
const AdminPanels = lazy(() => import('./components/AdminPanels').then(module => ({ default: module.AdminPanels })))
const ApplicationsPanel = lazy(() => import('./components/ApplicationsPanel').then(module => ({ default: module.ApplicationsPanel })))
type View = 'trash' | 'collaboration' | 'tasks' | 'notices' | 'models' | 'sources' | 'overview' | 'metrics' | 'libraries' | 'library' | 'documents' | 'search' | 'applications' | 'usage' | 'settings' | AdminView
type AuthMode = 'login' | 'register'
type Session = { token: string; account: AccountResponse; expiresAt: number }

const SESSION_KEY = 'jarvis-kb-session'
const PAGE_SIZE = 20
const workspacePaths: Record<View, string> = {
  overview: '/workspace',
  collaboration: '/workspace/collaboration',
  tasks: '/workspace/tasks',
  trash: '/workspace/trash',
  notices: '/workspace/notices',
  models: '/workspace/admin/models',
  sources: '/workspace/sources',
  metrics: '/workspace/metrics',
  libraries: '/workspace/libraries',
  library: '/workspace/libraries/detail',
  documents: '/workspace/documents',
  search: '/workspace/search',
  applications: '/workspace/applications',
  usage: '/workspace/account/usage',
  settings: '/workspace/account/settings',
  users: '/workspace/admin/users',
  roles: '/workspace/admin/roles',
  permissions: '/workspace/admin/permissions',
  templates: '/workspace/admin/templates',
  monitor: '/workspace/admin/monitor',
  logs: '/workspace/admin/logs',
}
const platformItems = [
  { id: 'search', name: '游乐场', icon: Search },
  { id: 'overview', name: '概览', icon: Gauge },
  { id: 'metrics', name: '数据看板', icon: ChartNoAxesColumnIncreasing },
  { id: 'libraries', name: '知识库', icon: LibraryBig },
  { id: 'collaboration', name: '共享与协作', icon: ContactRound },
  { id: 'tasks', name: '任务中心', icon: ListChecks },
  { id: 'applications', name: '应用管理', icon: Workflow },
  { id: 'sources', name: '数据源', icon: Layers3 },
  { id: 'documents', name: '所有文档', icon: Files },
] as const
const personalItems = [
  { id:'trash', name:'回收站', icon:Trash2 },
  { id: 'notices', name: '通知中心', icon: Bell },
  { id: 'usage', name: '资源用量', icon: HardDrive },
  { id: 'settings', name: '账号设置', icon: UserRoundCog },
] as const
const adminItems = [
  { id: 'models', name: '模型管理', icon: Cpu },
  { id: 'users', name: '用户管理', icon: UsersRound },
  { id: 'roles', name: '角色管理', icon: ShieldCheck },
  { id: 'permissions', name: '权限管理', icon: KeyRound },
  { id: 'templates', name: '配额模板', icon: SlidersHorizontal },
  { id: 'monitor', name: '资源监控', icon: MonitorCog },
  { id: 'logs', name: '操作日志', icon: ScrollText },
] as const
const navItems = [...platformItems, ...personalItems, ...adminItems]
const viewPermissions: Partial<Record<View, string>> = {
  trash: 'kb:trash', libraries: 'kb:list', library: 'kb:list', documents: 'document:read', metrics: 'dashboard:view',
  collaboration: 'collaboration:use', tasks: 'kb:tasks', notices: 'kb:tasks',
  applications: 'application:manage', sources: 'source:manage', search: 'kb:search',
}
function isAdminView(id: View): id is AdminView | 'models' {
  return adminItems.some(item => item.id === id)
}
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

      clearUploads()
      clearSearchSession()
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
    const disabled = (event: Event) => {
      if ((event as CustomEvent<string>).detail === token) leave('账号已停用，请联系管理员。')
    }
    window.addEventListener('jarvis:account-disabled', disabled)
    const ended = (event: Event) => {
      if ((event as CustomEvent<string>).detail === token) leave('已退出当前会话。')
    }
    window.addEventListener('jarvis:session-ended', ended)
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
      window.removeEventListener('jarvis:account-disabled', disabled)
      window.removeEventListener('jarvis:session-ended', ended)
      window.clearTimeout(timeout)
    }
  }, [token, session, needsVerification])

  function signIn(response: TokenResponse, account: AccountResponse) {
    clearSearchSession()
    clearUploads()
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

    clearUploads()
    clearSearchSession()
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
    <Suspense fallback={<main className="session-check" role="status">正在加载页面…</main>}>
    {view || isAuthPage ? (
      !session ? <AuthPage mode={mode} onModeChange={changeAuthMode} onSuccess={signIn} notice={authNotice}
        appearanceControl={<div className="auth-public-controls">
          <RouteLink href="/" navigate={navigate}>返回首页</RouteLink>
          <RouteLink href="/docs" navigate={navigate}>接口文档</RouteLink>
          {appearanceControl}
        </div>} />
        : !view || needsVerification ? <main className="session-check" aria-busy="true">
          <BrandLogo />
          <p role="status"><LoaderCircle size={16} className="spin" /> 正在确认登录状态</p>
        </main>
        : <ProtectedWorkspace key={session.token} session={session} appearanceControl={appearanceControl}
          view={view} routeSearch={search} onNavigate={navigate} onLogout={signOut} notify={setNotice} />
    ) : pathname === '/explore' || pathname === '/share' ? <PublicLibraryPanel key={pathname+search} token={session?.token} /> : <PublicSite page={pathname === '/docs' ? 'docs' : 'home'} signedIn={Boolean(session)}
      appearanceControl={appearanceControl} navigate={navigate} />}
    </Suspense>
    {notice && <div className="toast" role="status"><CircleCheck size={18} /><span>{notice}</span>
      <button className="icon-button" onClick={() => setNotice('')} aria-label="关闭提示"><X size={16} /></button></div>}
  </>
}

interface WorkspaceProps {
  session: Session
  appearanceControl: ReactNode
  view: View
  routeSearch: string
  onNavigate: Navigate
  onLogout: () => Promise<void>
  notify: (message: string) => void
}

function ProtectedWorkspace(props: WorkspaceProps) {
  const { session, view } = props
  const access = useResource<AccountAccess>(session.token, '/account/access', {}, 30_000)
  const previous = useRef(view)
  useEffect(() => {
    if (previous.current !== view) {
      previous.current = view
      access.refresh()
    }
    const changed = (event: Event) => {
      if ((event as CustomEvent<string>).detail === session.token) access.refresh()
    }
    const visible = () => { if (!document.hidden) access.refresh() }
    window.addEventListener('jarvis:access-changed', changed)
    document.addEventListener('visibilitychange', visible)
    return () => {
      window.removeEventListener('jarvis:access-changed', changed)
      document.removeEventListener('visibilitychange', visible)
    }
  }, [session.token, view])
  if (!access.data || access.error) return <main className="session-check">
    <Feedback {...access} />
    {access.error && <button className="text-button" onClick={() => void props.onLogout()}>退出登录</button>}
  </main>
  return <AccessContext.Provider value={access.data}><Workspace {...props} refreshAccess={access.refresh} /></AccessContext.Provider>
}

function Workspace({ session, appearanceControl, view, routeSearch, onNavigate, onLogout, notify, refreshAccess }:
    WorkspaceProps & { refreshAccess: () => void }) {
  const token = session.token
  const account = useAccount()
  const can = useCan()
  const listLibraries = can('kb:list')
  function visible(id: View) {
    const permission = viewPermissions[id]
    if (isAdminView(id)) return account.admin
    return (!permission || can(permission)) && (id !== 'search' || listLibraries)
  }
  const route = new URLSearchParams(routeSearch)
  const activeId = view === 'library' && listLibraries ? route.get('knowledgeBaseId') : null
  const [libraries, setLibraries] = useState<KnowledgeBaseSummary[]>([])
  const [overview, setOverview] = useState<Overview>()
  const [loadError, setLoadError] = useState('')
  const [loading, setLoading] = useState(true)
  const [reloadKey, setReloadKey] = useState(0)
  const [activeDetail, setActiveDetail] = useState<KnowledgeBaseResponse | null>(null)
  const [detailError, setDetailError] = useState('')
  const recentDocuments = overview?.recent ?? []
  const [editor, setEditor] = useState<KnowledgeBaseResponse | 'new' | null>(null)
  const [deleting, setDeleting] = useState<KnowledgeBaseResponse | null>(null)
  const [deletePending, setDeletePending] = useState(false)
  const [deleteError, setDeleteError] = useState('')
  const [quickOpen, setQuickOpen] = useState(false)
  const [hidden,setHidden]=useState<string[]>(['chart'])
  const workspaceEnabled=can('kb:workspace')
  const [uploadRequest, setUploadRequest] = useState(0)
  const [mobileNav, setMobileNav] = useState(false)
  const [accountOpen, setAccountOpen] = useState(false)
  const accountMenu = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (view !== 'overview' || !listLibraries) return
    let current = true
    setLoading(true)
    setLoadError('')
    void api.listKnowledgeBases(token, { page: 1, size: PAGE_SIZE }).then(result => {
      if (!current) return
      setLibraries(result.records)
      setLoadError('')
    }).catch(error => { if (current) setLoadError(explain(error)) })
      .finally(() => { if (current) setLoading(false) })
    return () => { current = false }
  }, [token, view, reloadKey, listLibraries])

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
    if (view !== 'overview' || !listLibraries) return
    let current = true
    const load = async () => {
      try {
        const data = await request<Overview>('/workspace/overview', { token })
        if (current) setOverview(data)
      } catch (error) { if(current) setLoadError(explain(error)) }
    }
    void load()
    const timer = window.setInterval(() => { if (!document.hidden) void load() }, 30_000)
    return () => { current = false; window.clearInterval(timer) }
  }, [token, view, reloadKey, listLibraries])

  useEffect(() => {
    const keydown = (event: KeyboardEvent) => {
      if (event.altKey && event.key.toLowerCase()==='u' && can('document:upload') && can('document:read') && !document.querySelector('dialog[open]')) {
        event.preventDefault()
        startUpload()
      }
      if (workspaceEnabled && (event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        setQuickOpen(true)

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
  }, [listLibraries])

  const activeLibrary = activeDetail?.id === activeId ? activeDetail : null
  const documentId = route.get('documentId')
  const chunkIndex = route.has('chunkIndex') ? Number(route.get('chunkIndex')) : undefined
  const documentTotal = overview?.documents ?? 0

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
    if (editor !== 'new' && ((request.embeddingModel && request.embeddingModel !== editor.embeddingModel)
        || (request.embeddingDimensions && request.embeddingDimensions !== editor.embeddingDimensions)
        || (request.embeddingProvider && request.embeddingProvider !== editor.embeddingProvider))) {
      const records = await api.listDocuments(token, editor.id, { size: 1 })
      if (records.total) {
        throw new Error('库内已有文档，请从知识库详情的「整库重建」迁移模型。原索引在切换完成前仍可使用。')
      }
    }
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
      if(can('kb:trash')) await request('/workspace/trash',{token,method:'POST',json:{kind:'LIBRARY',ids:[deleting.id]}})
      else await api.deleteKnowledgeBase(token, deleting.id)
      setLibraries(current => current.filter(library => library.id !== deleting.id))
      if (activeId === deleting.id) navigate('libraries')
      setDeleting(null)
      setReloadKey(value => value + 1)
      notify(can('kb:trash')?'知识库已移入回收站':'知识库已删除')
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
        {can('kb:update') && <button className="icon-button card-settings" title="编辑知识库" aria-label={'编辑 ' + library.name}
          onClick={() => setEditor(library)}><Settings2 size={17} /></button>}
      </div>
      <button className="library-link" onClick={() => openLibrary(library.id)}>
        <strong>{library.name}</strong>
        <span>{library.embeddingModel}</span>
      </button>
      {can('application:manage') && <div className="library-card-meta">
        <span>关联应用</span>
        <div className="library-card-apps">{library.applications.length === 0 ? <span>暂无</span> : library.applications.map(app => (
          <RouteLink key={app.appId} className="library-app-link" href={`${workspacePaths.applications}?${new URLSearchParams({ appId: app.appId })}`}
            navigate={onNavigate} title={app.enabled ? `管理 ${app.name}` : `管理 ${app.name}（已停用）`}>{app.name}</RouteLink>
        ))}</div>
      </div>}
      <div className="library-card-footer">
        <span><FileText size={14} />{library.documentCount} 份文档</span>
        <span>{library.enabled ? '对应用开放' : '对应用关闭'}</span>
        <time dateTime={library.updatedAt}>更新于 {modifiedDate.format(new Date(library.updatedAt))}</time>
      </div>
    </article>)}
    {showCreate && can('kb:create') && <button className="new-card" onClick={createLibrary}><span><Plus size={22} /></span><strong>新建知识库</strong></button>}
  </div>

  const navView = view === 'library' ? 'libraries' : view
  const selectedView = view === 'library' ? activeLibrary?.name ?? '知识库详情' : navItems.find(item => item.id === view)?.name
  const section = isAdminView(view) ? '系统管理' : view === 'trash' || view === 'usage' || view === 'settings' || view === 'notices' ? '个人中心' : '知识库'
  const menu = (label: string, items: readonly (typeof navItems[number])[]) => <div className="rail-section">
    <p className="rail-label">{label}</p>
    <nav aria-label={label === '常规' ? '知识库导航' : label}>
      {items.filter(item => visible(item.id)).map(item => <button key={item.id} className={'nav-button' + (navView === item.id ? ' nav-active' : '')}
        aria-current={navView === item.id ? 'page' : undefined} onClick={() => navigate(item.id)}>
        <item.icon size={18} strokeWidth={1.8} /><span>{item.name}</span>
        {navView === item.id && <span className="nav-indicator" />}
      </button>)}
    </nav>
  </div>

  return <div className="workspace-shell">
    {mobileNav && <button className="mobile-scrim" aria-label="关闭导航" onClick={() => setMobileNav(false)} />}
    <aside className={'sidebar iam-nav' + (mobileNav ? ' sidebar-open' : '')}>
      <button className="brand" onClick={() => navigate('overview')} aria-label="Jarvis 知识库工作台">
        <BrandLogo />
      </button>
      {menu('常规', platformItems)}
      {menu('个人中心', personalItems)}
      {account.admin && menu('系统管理', adminItems)}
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
          <span>{section}</span><ChevronRight size={15} /><strong>{selectedView}</strong>
        </div>
        <div className="topbar-actions">
          {workspaceEnabled && <button className="quick-search" onClick={() => setQuickOpen(true)} aria-label="全局搜索">
            <Search size={17} /><span>全局搜索</span><kbd>Ctrl K</kbd>
          </button>}
          {listLibraries && can('document:read') && <TaskCenter token={token} onOpen={openLibrary} />}
          {can('kb:tasks') && <NoticeBell token={token} view={view} onClick={() => navigate('notices')} />}
          {view !== 'settings' && appearanceControl}
          <div className="topbar-divider" />
          <div className="account-area" ref={accountMenu}>
            <button className="account-button" aria-label="账号操作" aria-expanded={accountOpen}
                onClick={() => setAccountOpen(!accountOpen)}><span className="avatar">{session.account.username.slice(0, 1).toUpperCase()}</span>
                <ChevronDown size={15} /></button>
                {accountOpen && <div className="account-menu"><strong>{session.account.username}</strong>
                  <button className="iam-account-link" onClick={() => { setAccountOpen(false); navigate('usage') }}><HardDrive size={16} />资源用量</button>
                  <button className="iam-account-link" onClick={() => { setAccountOpen(false); navigate('settings') }}><UserRoundCog size={16} />账号设置</button>
                  <button onClick={() => { setAccountOpen(false); void onLogout() }}><LogOut size={16} />退出登录</button></div>}
          </div>
        </div>
      </header>

      <WorkTabs url={workspacePaths[view]+routeSearch} title={selectedView??'工作页'} navigate={onNavigate} enabled={workspaceEnabled && visible(view) && !isAdminView(view)}>
        <Suspense fallback={<p className="ws-empty" role="status">正在加载…</p>}>
        {!visible(view) ? <div className="empty-card" role="alert">
          <ShieldAlert size={24} /><h2>暂无访问权限</h2><p>如需开通此功能，请联系管理员。</p>
          <button className="text-button" onClick={() => navigate('overview')}>返回概览</button>
        </div> : <>
        {view === 'trash' && <TrashPanel token={token} preferences={workspaceEnabled}/>}
        {view === 'models' && <ModelsPanel token={token} />}
        {view === 'collaboration' && <CollaborationPanel key={routeSearch} token={token}/>}
        {(view === 'tasks' || view === 'notices') && <FlowList key={view} token={token} view={view}/>}
        {isAdminView(view) && view !== 'models' && <Suspense fallback={<p role="status">正在加载管理页面…</p>}>
          <AdminPanels key={view} token={token} view={view} refreshAccess={refreshAccess} notify={notify} />
        </Suspense>}
        {(view === 'usage' || view === 'settings') && <PersonalPanel token={token} settings={view === 'settings'} refresh={refreshAccess} appearance={appearanceControl} />}
        {view === 'overview' && loadError && <div className="notice error-notice" role="alert"><span>{loadError}</span>
          <button className="text-button" onClick={() => setReloadKey(value => value + 1)}><RefreshCw size={14} /> 重试</button></div>}

        {view === 'applications' && <Suspense fallback={<p role="status">正在加载应用…</p>}>
          <div className="view-enter"><ApplicationsPanel token={token} notify={notify}
            focusAppId={route.get('appId')} onFocusAppClose={() => onNavigate(workspacePaths.applications, true)} /></div>
        </Suspense>}
        {view === 'overview' && <div className="view-enter" key="overview">
          <section className="hero" aria-label="知识库概览">
            <div className="hero-copy">
              <h1>概览</h1>
            </div>
            <div className="hero-actions">
              {workspaceEnabled&&<Preferences token={token} onLayout={setHidden}/>}
              {can('kb:create') && <button className="button primary" onClick={createLibrary}><Plus size={18} /> 新建知识库</button>}
              {can('document:upload') && can('document:read') && <button className="button secondary" onClick={startUpload}><Upload size={17} /> 上传文档</button>}
            </div>
          </section>
          {!listLibraries ? <div className="empty-card"><ShieldAlert size={24} /><h2>尚未开通知识库访问权限</h2>
            <button className="text-button" onClick={() => navigate('usage')}>查看资源用量</button></div> : <>
          {!hidden.includes('statistics')&&<section className="stats-grid" aria-label="工作区统计">
            <Stat icon={LibraryBig} label="知识库" value={overview?.libraries ?? 0} detail="工作区知识库" tone="0" loading={loading||!overview} />
            <Stat icon={Files} label="文档引用" value={documentTotal} detail={`${overview?.files??0} 份原文件 · ${space(overview?.bytes??0)}`} tone="1" loading={loading||!overview} />
            <Stat icon={CircleCheck} label="已发布索引" value={overview?.published??0}
              detail={`共 ${overview?.chunks??0} 个切片`} tone="2" loading={loading||!overview} />
            <Stat icon={Activity} label="待处理" value={overview?.active??0}
              detail={`另有 ${overview?.failed??0} 份索引失败`} tone="3" loading={loading||!overview} />
          </section>}
          {!hidden.includes('chart')&&can('dashboard:view')&&<WorkspaceCharts token={token}/>}
          <div className="overview-grid" style={hidden.includes('libraries')||hidden.includes('recent')?{gridTemplateColumns:'1fr'}:undefined}>
            {!hidden.includes('libraries')&&<section>
              <div className="section-heading"><div><h2>知识库</h2><p>打开知识库，管理文档和索引。</p></div>
                <button className="text-button" onClick={() => navigate('libraries')}>全部知识库 <ArrowRight size={16} /></button>
              </div>
              {libraryCards(libraries.slice(0, 3))}
            </section>}
            {!hidden.includes('recent')&&can('document:read') && <section className="recent-section">
              <div className="section-heading"><div><h2>最近文档</h2><p>按上传时间显示</p></div>
                <button className="icon-button recent-arrow" aria-label="打开所有文档" onClick={() => navigate('documents')}><ArrowUpRight size={18} /></button></div>
              <RecentDocuments documents={recentDocuments.slice(0, 4)} onOpen={doc => openDocument(doc.knowledgeBaseId, doc.id)} />
            </section>}
          </div>
          </>}
        </div>}

        {view === 'metrics' && <div className="view-enter" key="metrics">
          <div className="page-heading"><div><h1>数据看板</h1></div></div>
          <SearchMetricsPanel token={token} />
          <WorkspaceCharts token={token} />
        </div>}
        {view === 'libraries' && <LibrariesView key="libraries" token={token} reloadKey={reloadKey}
          onCreate={createLibrary} renderCards={libraryCards} />}

        {view === 'sources' && <div className="view-enter"><div className="page-heading"><h1>数据源</h1></div>
          <DataSourcesPanel token={token} onSynced={() => setReloadKey(v=>v+1)}/></div>}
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
              {can('kb:search') && <RouteLink className="button secondary" href={`${workspacePaths.search}?${new URLSearchParams({ knowledgeBaseId: activeLibrary.id })}`}
                navigate={onNavigate}><Search size={16} />检索此库</RouteLink>}
              {can('kb:update') && <button className="icon-button panel-action" aria-label="知识库设置" title="知识库设置"
                onClick={() => setEditor(activeLibrary)}><Settings2 size={19} /></button>}
              {can('kb:delete') && <button className="icon-button panel-action danger-icon" aria-label="删除知识库" title="删除知识库"
                onClick={() => showDelete(activeLibrary)}><Trash2 size={18} /></button>}
            </div>}
          </div>
          {!activeId || detailError ? <div className="empty-card" role="alert"><BookOpen size={24} /><h2>{activeId ? detailError : '请选择知识库'}</h2></div>
            : activeLibrary ? <>
              <LibraryTools overview={<LibraryDetails key={'summary-' + activeLibrary.id} token={token} library={activeLibrary} />} key={activeLibrary.id} token={token} library={activeLibrary} selectedTab={documentId ? null : route.get('tab')}
                onTab={tab => onNavigate(workspacePaths.library + '?' + new URLSearchParams({ knowledgeBaseId: activeLibrary.id, tab }))}
                onOpenDocument={openDocument} onChanged={() => setReloadKey(value => value + 1)}>
                <DocumentsPanel token={token} library={activeLibrary} knowledgeBaseId={activeLibrary.id} refreshKey={reloadKey}
                  selectedDocumentId={documentId} onSelectDocument={id => openLibrary(activeLibrary.id, id ?? undefined, undefined, true)}
                  initialChunkIndex={chunkIndex !== undefined && Number.isInteger(chunkIndex) && chunkIndex >= 0 ? chunkIndex : undefined}
                  onDocumentsChange={() => setReloadKey(value => value + 1)} />
              </LibraryTools>
            </>
            : <p role="status">正在读取知识库…</p>}
        </div>}
        </>}
        </Suspense>
      </WorkTabs>
    </div>

    {editor && can(editor === 'new' ? 'kb:create' : 'kb:update') && <LibraryEditor token={token} library={editor === 'new' ? undefined : editor} onSave={saveLibrary} onClose={() => setEditor(null)} />}
    {deleting && can('kb:delete') && <Modal title="删除知识库" onClose={() => { if (!deletePending) setDeleting(null) }}>
      <h2>删除知识库</h2><p className="modal-lead">{can('kb:trash')?'将移入回收站':'将永久删除'}「{deleting.name}」。原文件仍保留。应用授权、分享、同步源和协作授权不会随库恢复。</p>
      {deleteError && <p className="form-error" role="alert">{deleteError}</p>}
      <div className="modal-actions"><button className="button secondary" disabled={deletePending} onClick={() => setDeleting(null)}>取消</button>
        <button className="button destructive" disabled={deletePending} onClick={() => void confirmDelete()}>{deletePending ? '删除中…' : '确认删除'}</button></div>
    </Modal>}
    {quickOpen && workspaceEnabled && <Finder token={token} navigate={onNavigate} onClose={()=>setQuickOpen(false)}/>}
  </div>
}

function LibrariesView({ token, reloadKey, onCreate, renderCards }: {
  token: string
  reloadKey: number
  onCreate: () => void
  renderCards: (libraries: KnowledgeBaseSummary[], showCreate: boolean) => ReactNode
}) {
  const can = useCan()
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
      {can('kb:create') && <div className="page-actions"><ImportLibrary token={token}/><button className="button primary" onClick={onCreate}><Plus size={18} /> 新建知识库</button></div>}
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
      {can('application:manage') && <label className="filter-field">绑定应用
        <select value={appId} onChange={event => { setAppId(event.target.value); setPage(1) }}>
          <option value="">全部应用</option>
          <option value="unbound">未绑定应用</option>
          {appId && appId !== 'unbound' && !applications.some(app => app.appId === appId) &&
            <option value={appId}>原选应用</option>}
          {applications.map(app => <option key={app.appId} value={app.appId}>{app.name}{app.enabled ? '' : '（已停用）'}</option>)}
        </select>
      </label>}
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

function LibraryDetails({ library, token }: { library: KnowledgeBaseResponse; token: string }) {
  const [totals, setTotals] = useState<Pick<Overview, 'documents' | 'chunks' | 'bytes' | 'active'>>()
  const [statsError, setStatsError] = useState('')
  useEffect(() => {
    let live = true
    let timer: number | undefined
    async function load() {
      try {
        const data = await request<Pick<Overview, 'documents' | 'chunks' | 'bytes' | 'active'>>('/workspace/library', {
          token, query: { knowledgeBaseId: library.id },
        })
        if (!live) return
        setTotals(data)
        setStatsError('')
        if (data.active) timer = window.setTimeout(load, 30_000)
      } catch (error) {
        if (live) setStatsError(explain(error))
      }
    }
    void load()
    return () => { live = false; window.clearTimeout(timer) }
  }, [token, library])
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
      <div><dt>文档引用</dt><dd>{totals ? totals.documents.toLocaleString() + ' 份' : '—'}</dd></div>
      <div><dt>引用容量</dt><dd>{totals ? space(totals.bytes) : '—'}</dd></div>
      <div><dt>已发布切片</dt><dd>{totals ? totals.chunks.toLocaleString() + ' 片' : '—'}</dd></div>
      <div className="library-details-id"><dt>知识库 ID</dt><dd><code>{library.id}</code></dd></div>
    </dl>
    {statsError && <p role="alert" className="ws-error">{statsError}</p>}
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

function RecentDocuments({ documents, onOpen }: { documents: Task[]; onOpen: (document: Task) => void }) {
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
