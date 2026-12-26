import { request, type KnowledgeSearchMatch, type PageResult } from '../api'

export interface SearchPageProps {
  token: string
  initialKnowledgeBaseId?: string
  onOpenDocument?: (knowledgeBaseId: string, documentId: string, chunkIndex: number) => void
}

export interface Strategy {
  mode?: 'HYBRID' | 'VECTOR' | 'KEYWORD'
  topK?: number
  minScore?: number
  titleWeight?: number
  keywordWeight?: number
  vectorWeight?: number
  rerankModel?: 'LOCAL' | 'RRF'
  contextWindow?: number
  deduplicate?: boolean
}

export interface Filters {
  metadata?: Record<string,string>
  documentIds?: string[]
  tags?: string[]
  formats?: string[]
  from?: string
  to?: string
}

export interface Settings {
  knowledgeBaseId: string
  strategy: Strategy
  filters: Filters
}

export interface SearchInput {
  question: string
  knowledgeBaseIds: string[]
  strategy: Strategy
  filters: Filters
}

export interface Match extends KnowledgeSearchMatch {
  score: number
  ranks: Record<string, number>
  scoreDetails?: { vector:number; keyword:number; title:number; rankFusion:number; titleBonus:number; model:number; manual:number; action?: 'PIN'|'DEMOTE' }
  context: { chunkId: string; chunkIndex: number; content: string; headingPath: string | null }[]
}

export interface SearchOutput {
  requestId: string
  elapsedMs: number
  cache: 'HIT' | 'MISS' | 'SKIPPED' | 'ERROR'
  records: Match[]
  libraries: { knowledgeBaseId: string; name: string; status: 'HIT' | 'NO_MATCH' | 'EMPTY'; matches: number; strategy: Required<Strategy> }[]
  trace?: {channel:string; model:string; elapsedMs:number; count:number; queries:string[]; knowledgeBaseIds:string[]}[]
  diagnostics: {
    knowledgeBaseIds: string[]; model: string; inputVersion: number
    channel: string; count: number; elapsedMs: number; embeddingMs: number
  }[]
}

export interface Sample {
  question: string
  documentIds: string[]
  chunkIds: string[]
}

export interface Dataset {
  evaluationId?: string
  name: string
  samples: Sample[]
}

export interface Plan {
  name: string
  knowledgeBaseIds: string[]
  strategy: Strategy
}

export interface Report {
  runId: string
  createdAt: string
  results: {
    plan: Plan
    settings: Settings[]
    hitAtK: number
    recallAtK: number
    mrr: number
    averageMs: number
    p95Ms: number
    outcomes: {
      question: string
      firstRank: number | null
      recall: number
      elapsedMs: number
      hits: (Pick<Match, 'knowledgeBaseId' | 'documentId' | 'fileName' | 'chunkIndex' | 'chunkId'> & { expected: boolean })[]
    }[]
  }[]
}

export interface Evidence {
  documentId: string
  fileName: string
  chunkId: string
  chunkIndex: number
  headingPath?: string
  excerpt: string
}

interface Sources { count: number; sources: Evidence[] }
export interface Graph {
  scanned: number
  truncated: boolean
  nodes: (Sources & { term: string })[]
  edges: (Sources & { source: string; target: string })[]
}

const base = '/knowledge-bases/search'
const evaluations = base + '/evaluations'
export const searchApi = {
  search: (token: string, json: SearchInput) =>
    request<SearchOutput>(base, { token, method: 'POST', json }),
  settings: (token: string, knowledgeBaseId: string) =>
    request<Settings>(base + '/strategy', { token, query: { knowledgeBaseId } }),
  saveSettings: (token: string, json: Partial<Settings>) =>
    request<Settings>(base + '/strategy', { token, method: 'PUT', json }),
  datasets: (token: string, page: number) =>
    request<PageResult<Dataset>>(evaluations, { token, query: { page, size: 10 } }),
  save: (token: string, json: Dataset) =>
    request<Dataset>(evaluations, { token, method: 'POST', json }),
  remove: (token: string, evaluationId: string) =>
    request<null>(evaluations, { token, method: 'DELETE', query: { evaluationId } }),
  run: (token: string, evaluationId: string, plans: Plan[]) =>
    request<Report>(evaluations + '/run', { token, method: 'POST', json: { evaluationId, plans } }),
  history: (token: string, evaluationId: string, page: number) =>
    request<PageResult<Report>>(evaluations + '/history', { token, query: { evaluationId, page, size: 1 } }),
  graph: (token: string, knowledgeBaseId: string, term: string) =>
    request<Graph>(base + '/graph', { token, query: { knowledgeBaseId, term } }),
}
