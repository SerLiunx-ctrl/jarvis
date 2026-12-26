import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import {
  ArrowUpRight,
  ChevronLeft,
  ChevronRight,
  CircleAlert,
  FileText,
  LoaderCircle,
  ScanSearch,
  Search,
  SearchX,
} from 'lucide-react'
import { ApiError, api, type KnowledgeBaseSummary, type KnowledgeSearchMatch, type PageResult } from '../api'
import { formatDocumentSource } from './documentSource'
import './SearchPlayground.css'

interface SearchPlaygroundProps {
  token: string
  initialKnowledgeBaseId?: string
  onOpenDocument: (knowledgeBaseId: string, documentId: string, chunkIndex: number) => void
}

type SearchExecution = { token: string; question: string } & (
  | { status: 'loading' }
  | { status: 'success'; records: KnowledgeSearchMatch[] }
  | { status: 'error'; message: string }
)

type ResultOrder = 'similarity' | 'relevance'

interface ValidationError {
  field: 'libraries' | 'question' | 'topK'
  message: string
}

const MAX_QUESTION_LENGTH = 1200
const MAX_TOP_K = 20
const SCOPE_PAGE_SIZE = 12

export function SearchPlayground(props: SearchPlaygroundProps) {
  return <SearchWorkspace key={props.initialKnowledgeBaseId ?? ''} {...props} />
}

function SearchWorkspace({
  token,
  initialKnowledgeBaseId,
  onOpenDocument,
}: SearchPlaygroundProps) {
  const questionId = useId()
  const topKId = useId()
  const validationId = useId()
  const countId = useId()
  const requestVersion = useRef(0)
  const questionInput = useRef<HTMLTextAreaElement>(null)
  const topKInput = useRef<HTMLInputElement>(null)
  const scopeInput = useRef<HTMLFieldSetElement>(null)
  const initializedScope = useRef(Boolean(initialKnowledgeBaseId))
  const [scopePage, setScopePage] = useState(1)
  const [scope, setScope] = useState<PageResult<KnowledgeBaseSummary> | null>(null)
  const [scopePending, setScopePending] = useState(true)
  const [scopeError, setScopeError] = useState('')
  const [scopeRevision, setScopeRevision] = useState(0)
  const [selectedLibraries, setSelectedLibraries] = useState(initialKnowledgeBaseId ? [initialKnowledgeBaseId] : [])
  const [question, setQuestion] = useState('')
  const [topK, setTopK] = useState('5')
  const [validationError, setValidationError] = useState<ValidationError | null>(null)
  const [execution, setExecution] = useState<SearchExecution | null>(null)
  const [resultOrder, setResultOrder] = useState<ResultOrder>('similarity')
  const activeExecution = execution?.token === token ? execution : null
  const records = activeExecution?.status === 'success' ? activeExecution.records : []
  const displayedRecords = resultOrder === 'similarity'
    ? [...records].sort((left, right) => right.similarity - left.similarity)
    : records
  const isLoading = activeExecution?.status === 'loading'
  const questionLength = Array.from(question.trim()).length

  useEffect(() => {
    return () => {
      requestVersion.current += 1
    }
  }, [token])

  useEffect(() => {
    let current = true
    setScopePending(true)
    setScopeError('')
    void api.listKnowledgeBases(token, { page: scopePage, size: SCOPE_PAGE_SIZE }).then(result => {
      if (!current) return
      setScope(result)
      if (!initializedScope.current && result.records.length) {
        initializedScope.current = true
        setSelectedLibraries([result.records[0].id])
      }
    }).catch(error => {
      if (current) setScopeError(error instanceof ApiError ? error.message : '暂时无法读取知识库，请重试。')
    }).finally(() => {
      if (current) setScopePending(false)
    })
    return () => { current = false }
  }, [token, scopePage, scopeRevision])

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (isLoading) return
    const submittedQuestion = question.trim()
    if (!selectedLibraries.length) {
      setValidationError({ field: 'libraries', message: '请至少勾选一个知识库。' })
      scopeInput.current?.querySelector('input')?.focus()
      return
    }
    if (questionLength === 0 || questionLength > MAX_QUESTION_LENGTH) {
      setValidationError({
        field: 'question',
        message: questionLength === 0 ? '请输入检索问题。' : `问题最多可输入 ${MAX_QUESTION_LENGTH} 个字符。`,
      })
      questionInput.current?.focus()
      return
    }

    const submittedTopK = Number(topK)
    if (!Number.isInteger(submittedTopK) || submittedTopK < 1 || submittedTopK > MAX_TOP_K) {
      setValidationError({ field: 'topK', message: `返回条数须为 1 至 ${MAX_TOP_K} 的整数。` })
      topKInput.current?.focus()
      return
    }

    setValidationError(null)
    const version = ++requestVersion.current
    const submission = { token, question: submittedQuestion }
    setExecution({ ...submission, status: 'loading' })

    try {
      const { records } = await api.search(token, {
        knowledgeBaseIds: selectedLibraries,
        question: submittedQuestion,
        topK: submittedTopK,
      })
      if (version === requestVersion.current) {
        setExecution({ ...submission, status: 'success', records })
      }
    } catch (error) {
      if (version === requestVersion.current) {
        setExecution({
          ...submission,
          status: 'error',
          message: error instanceof ApiError ? error.message : '暂时无法完成检索，请稍后重试。',
        })
      }
    }
  }

  return (
    <section className="kb-search" aria-label="知识库检索请求和结果">
      <form className="kb-search__form" onSubmit={handleSubmit} noValidate>
        <fieldset ref={scopeInput} className="kb-search__scope" aria-describedby={validationError?.field === 'libraries' ? validationId : undefined}>
          <legend>检索范围</legend>
          <div className="kb-search__scope-status">已选 {selectedLibraries.length} 个知识库</div>
          {scopePending ? <p role="status">正在读取知识库…</p> : scopeError ? (
            <p role="alert">{scopeError} <button className="text-button" type="button" onClick={() => setScopeRevision(value => value + 1)}>重试</button></p>
          ) : scope?.records.length ? (
            <div className="kb-search__scope-options">
              {scope.records.map(library => <label key={library.id} className="kb-search__scope-option">
                <input type="checkbox" checked={selectedLibraries.includes(library.id)} onChange={event => {
                  const checked = event.target.checked
                  initializedScope.current = true
                  setSelectedLibraries(ids => checked ? [...ids, library.id] : ids.filter(id => id !== library.id))
                  if (validationError?.field === 'libraries') setValidationError(null)
                }} />
                <span>{library.name}</span>
              </label>)}
            </div>
          ) : <p>暂无可检索的知识库。</p>}
          {scope && scope.total > scope.size && <nav className="kb-search__scope-pages" aria-label="检索范围分页">
            <button className="icon-button" type="button" aria-label="上一页" disabled={scopePending || scopePage <= 1}
              onClick={() => setScopePage(page => page - 1)}><ChevronLeft size={16} /></button>
            <span>{scopePage} / {Math.ceil(scope.total / scope.size)}</span>
            <button className="icon-button" type="button" aria-label="下一页" disabled={scopePending || scopePage * scope.size >= scope.total}
              onClick={() => setScopePage(page => page + 1)}><ChevronRight size={16} /></button>
          </nav>}
        </fieldset>
        <label className="kb-search__question-label" htmlFor={questionId}>检索问题</label>
        <textarea
          id={questionId}
          ref={questionInput}
          value={question}
          onChange={(event) => {
            setQuestion(event.target.value)
            if (validationError?.field === 'question') setValidationError(null)
          }}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.nativeEvent.isComposing) {
              event.preventDefault()
              event.currentTarget.form?.requestSubmit()
            }
          }}
          placeholder="输入你想在知识库中查找的问题"
          rows={4}
          required
          aria-invalid={validationError?.field === 'question' || questionLength > MAX_QUESTION_LENGTH}
          aria-describedby={validationError?.field === 'question' ? `${countId} ${validationId}` : countId}
        />
        <div className="kb-search__form-footer">
          <div className="kb-search__limit-field">
            <label htmlFor={topKId}>返回条数</label>
            <input
              id={topKId}
              ref={topKInput}
              type="number"
              inputMode="numeric"
              min={1}
              max={MAX_TOP_K}
              step={1}
              required
              value={topK}
              onChange={(event) => {
                setTopK(event.target.value)
                if (validationError?.field === 'topK') setValidationError(null)
              }}
              aria-invalid={validationError?.field === 'topK'}
              aria-describedby={validationError?.field === 'topK' ? validationId : undefined}
            />
          </div>
          <div className="kb-search__actions">
            <span id={countId} className="kb-search__count">{questionLength} / {MAX_QUESTION_LENGTH}</span>
            <button className="kb-search__submit" type="submit" disabled={isLoading}>
              {isLoading
                ? <LoaderCircle className="kb-search__spinner" size={17} aria-hidden="true" />
                : <Search size={17} aria-hidden="true" />}
              {isLoading ? '检索中' : '开始检索'}
            </button>
          </div>
        </div>
        {validationError && <p className="kb-search__validation" id={validationId} role="alert">{validationError.message}</p>}
      </form>

      <section className="kb-search__results" aria-label="检索结果" aria-busy={isLoading}>
        <div className="kb-search__results-heading">
          <h2>检索结果</h2>
          {activeExecution?.status === 'success' && (
            <div className="kb-search__result-controls">
              <span>{records.length} 条命中</span>
              {records.length > 1 && (
                <label className="kb-search__order">
                  排序
                  <select value={resultOrder} onChange={(event) => setResultOrder(event.target.value as ResultOrder)}>
                    <option value="similarity">向量相似度</option>
                    <option value="relevance">综合相关性</option>
                  </select>
                </label>
              )}
            </div>
          )}
        </div>
        {!activeExecution && (
          <div className="kb-search__state">
            <span className="kb-search__state-icon"><ScanSearch size={26} aria-hidden="true" /></span>
            <h3>等待检索</h3>
            <p>执行检索后，命中的切片会显示在这里。</p>
          </div>
        )}
        {activeExecution?.status === 'loading' && (
          <div className="kb-search__state" role="status">
            <span className="kb-search__state-icon"><LoaderCircle className="kb-search__spinner" size={26} aria-hidden="true" /></span>
            <h3>正在检索文档切片</h3>
          </div>
        )}
        {activeExecution?.status === 'error' && (
          <div className="kb-search__state kb-search__state--error" role="alert">
            <span className="kb-search__state-icon"><CircleAlert size={26} aria-hidden="true" /></span>
            <h3>检索失败</h3>
            <p>{activeExecution.message}</p>
          </div>
        )}
        {activeExecution?.status === 'success' && activeExecution.records.length === 0 && (
          <div className="kb-search__state" role="status">
            <span className="kb-search__state-icon"><SearchX size={26} aria-hidden="true" /></span>
            <h3>未命中文档切片</h3>
            <p>可以换一个问题，或检查文档是否已完成索引。</p>
          </div>
        )}
        {activeExecution?.status === 'success' && activeExecution.records.length > 0 && (
          <>
            <p className="kb-search__query" title={activeExecution.question} role="status">{activeExecution.question}</p>
            <ul className="kb-search__matches" role="list">
              {displayedRecords.map((match) => (
                <li className="kb-search__match" key={match.chunkId}>
                  <div className="kb-search__match-header">
                    <div className="kb-search__file">
                      <span className="kb-search__file-icon"><FileText size={18} aria-hidden="true" /></span>
                      <div>
                        <h3>{match.fileName}</h3>
                        <p>{[match.knowledgeBaseName, formatDocumentSource(match)].filter(Boolean).join(' · ')}</p>
                      </div>
                    </div>
                    <span className="kb-search__score" title="问题与切片向量的余弦相似度">
                      向量相似度 <strong>{match.similarity.toFixed(3)}</strong>
                    </span>
                  </div>
                  <p className="kb-search__snippet">{match.content}</p>
                  <div className="kb-search__match-footer">
                    <span>切片 {match.chunkIndex + 1}</span>
                    <button
                      className="kb-search__source"
                      type="button"
                      onClick={() => onOpenDocument(match.knowledgeBaseId, match.documentId, match.chunkIndex)}
                      aria-label={`查看 ${match.fileName} 的第 ${match.chunkIndex + 1} 个切片`}
                    >
                      查看来源<ArrowUpRight size={15} aria-hidden="true" />
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          </>
        )}
      </section>
    </section>
  )
}

export default SearchPlayground
