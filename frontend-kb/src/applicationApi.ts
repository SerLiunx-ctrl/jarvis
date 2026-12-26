import { request, type ApplicationCredentialResponse, type ApplicationResponse, type PageResult } from './api'

export const permissionLabels = {
  SEARCH: '检索',
  READ_DOCUMENTS: '查看文档',
  UPLOAD: '上传',
  DELETE_DOCUMENTS: '删除文档',
  MANAGE: '管理知识库',
} as const
export type Permission = keyof typeof permissionLabels
export type Grant = { knowledgeBaseId: string; permissions: Permission[] }
export type ApplicationPolicy = {
  allowCreate: boolean
  requestsPerMinute: number
  dailyQuota: number
  keyExpiresAt: string | null
  grants: Grant[]
}
export interface ApplicationCall {
  id: string
  appId: string
  appName: string | null
  knowledgeBaseIds: string[]
  operation: string
  httpStatus: number
  success: boolean
  elapsedMs: number
  createdAt: string
}

export const eventLabels = {
  DOCUMENT_UPDATED: '文档更新',
  INDEX_COMPLETED: '索引完成',
  INDEX_FAILED: '索引失败',
  REBUILD_COMPLETED: '整库重建完成',
} as const
export type WebhookEvent = keyof typeof eventLabels
export interface Subscription {
  url: string | null
  events: WebhookEvent[]
  pending: number
  delivered: number
  failed: number
  lastAttemptAt: string | null
}

const base = '/applications'
const webhook = base + '/webhook'
export const applicationApi = {
  read: (token: string, appId: string) =>
    request<ApplicationPolicy>(base + '/policy', { token, query: { appId } }),
  create: (token: string, name: string, policy: ApplicationPolicy) =>
    request<ApplicationCredentialResponse>(base, { token, method: 'POST', json: { name, policy } }),
  save: (token: string, appId: string, name: string, policy: ApplicationPolicy) =>
    request<ApplicationResponse>(base, { token, method: 'PUT', json: { appId, name, policy } }),
  calls: (token: string, page: number, appId?: string, knowledgeBaseId?: string) =>
    request<PageResult<ApplicationCall>>(base + '/calls', { token, query: { appId, knowledgeBaseId, page, size: 20 } }),
  subscription: (token: string, appId: string) =>
    request<Subscription>(webhook, { token, query: { appId } }),
  subscribe: (token: string, appId: string, url: string, events: WebhookEvent[]) =>
    request<{ secret: string }>(webhook, { token, method: 'PUT', json: { appId, url, events } }),
  unsubscribe: (token: string, appId: string) =>
    request<null>(webhook, { token, method: 'DELETE', query: { appId } }),
}
