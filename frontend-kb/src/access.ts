import { createContext, useContext, useEffect, useState } from 'react'
import { request, type PageResult } from './api'

export type Limits = Record<string, number>
export interface AccountAccess {
  accountId: string
  username: string
  createdAt: string
  lastLoginAt: string | null
  enabled: boolean
  admin: boolean
  policyVersion: number
  roles: string[]
  roleIds: string[]
  templateId: string
  templateName: string
  permissions: string[]
  allow: string[]
  deny: string[]
  overrides: Limits
  limits: Limits
  usage: Limits
}
export interface Capability { code: string; name: string; group: string; description: string }
interface ManagedPolicy {
  id: string
  code: string | null
  name: string
  description: string
  system: boolean
  members: number
}
export interface Role extends ManagedPolicy { permissions: string[] }
export interface Template extends ManagedPolicy { limits: Limits }
export interface SessionInfo { sessionId: string; current: boolean; issuedAt: string; expiresAt: string }
export interface Log { id: string; operator: string; action: string; target: string; detail: string; createdAt: string }
export interface Monitor {
  accounts: number
  enabledAccounts: number
  storageBytes: number
  activeSearches: number
  activeIndexes: number
  queued: number
  searchLimit: number
  indexLimit: number
  modelLimit: number
  activeModels: number
}

export const AccessContext = createContext<AccountAccess | null>(null)
export function useAccount() {
  const account = useContext(AccessContext)
  if (!account) throw new Error('请先加载账号权限')
  return account
}
export function allows(account: AccountAccess, code: string) {
  return account.permissions.includes(code)
}
export function useCan() {
  const account = useAccount()
  return (code: string) => allows(account, code)
}

export function message(error: unknown) {
  return error instanceof Error ? error.message : '请求失败，请稍后重试。'
}

type Query = Record<string, string | number | boolean | undefined>
export function useResource<T>(token: string, path: string, query: Query = {}, poll?: number) {
  const [revision, setRevision] = useState(0)
  const [data, setData] = useState<T>()
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)
  const serialized = JSON.stringify(query)
  useEffect(() => {
    let active = true
    let timeout: number | undefined
    async function load() {
      try {
        const result = await request<T>(path, { token, query: JSON.parse(serialized) })
        if (active) { setData(result); setError('') }
      } catch (e) {
        if (active) setError(message(e))
      } finally {
        if (active) {
          setLoading(false)
          if (poll) timeout = window.setTimeout(load, poll)
        }
      }
    }
    setLoading(true)
    setError('')
    void load()
    return () => { active = false; clearTimeout(timeout) }
  }, [token, path, serialized, revision, poll])
  return { data, error, loading, refresh: () => setRevision(v => v + 1) }
}

export function usePage<T>(token: string, path: string, fixed?: Query) {
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(20)
  const [filters, setFilters] = useState<Query>({})
  const resource = useResource<PageResult<T>>(token, path, { ...fixed, ...filters, page, size })
  const { data, loading } = resource
  useEffect(() => {
    if (!loading && data && data.page > 1 && !data.records.length) {
      setPage(Math.max(1, Math.ceil(data.total / size)))
    }
  }, [data, loading, size])
  return {
    ...resource, page, size, setPage,
    setSize: (value: number) => { setSize(value); setPage(1) },
    search: (value: Query) => { setFilters(value); setPage(1); resource.refresh() },
  }
}

// 筛选框与分配面板需要完整选项，按接口的单页上限依次获取。
export function useCatalog(token: string) {
  const [catalog, setCatalog] = useState<{ roles: Role[]; templates: Template[]; permissions: Capability[] }>()
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  useEffect(() => {
    let live = true
    async function all<T>(path: string) {
      const entries: T[] = []
      for (let page = 1; live; page++) {
        const response = await request<PageResult<T>>(path, { token, query: { page, size: 100 } })
        entries.push(...response.records)
        if (entries.length >= response.total || !response.records.length) break
      }
      return entries
    }
    setError('')
    void Promise.all([all<Role>('/admin/roles'), all<Template>('/admin/templates'),
      request<Capability[]>('/admin/permissions', { token })])
      .then(([roles, templates, permissions]) => { if (live) setCatalog({ roles, templates, permissions }) })
      .catch(e => { if (live) setError(message(e)) })
    return () => { live = false }
  }, [token, revision])
  return { catalog, error, refresh: () => setRevision(v => v + 1) }
}

export const quotaGroups = [
  { name: '存储与内容', keys: ['storageBytes', 'fileBytes', 'libraries', 'files', 'chunks'] },
  { name: '检索与索引', keys: ['searchConcurrency', 'indexConcurrency', 'pendingTasks', 'dailySearches', 'dailyOcrPages'] },
  { name: '应用与开放接口', keys: ['applications', 'sources', 'openPerMinute', 'openDaily'] },
]
export const quotaNames: Record<string, string> = {
  storageBytes: '文件存储', fileBytes: '单文件上限', libraries: '知识库', files: '原文件', chunks: '已发布切片',
  searchConcurrency: '检索并发', indexConcurrency: '向量化并发', pendingTasks: '待处理任务', dailySearches: '今日检索次数',
  dailyOcrPages: '今日 OCR 页数', applications: '应用', sources: '数据源', openPerMinute: '每分钟开放调用', openDaily: '今日开放调用',
}
export function quotaValue(key: string, value?: number) {
  if (value === undefined) return '—'
  if (value === -1) return '不限'
  if (!key.endsWith('Bytes')) return value.toLocaleString('zh-CN')
  const unit = value < 1024 ? 0 : Math.min(Math.floor(Math.log(value) / Math.log(1024)), 4)
  return (value / 1024 ** unit).toLocaleString('zh-CN', { maximumFractionDigits: 2 }) + ' ' + ['B','KiB','MiB','GiB','TiB'][unit]
}
