import { useCan } from '../access'
import { request } from '../api'
import { useEffect, useRef, useState, type FormEvent } from 'react'
import { ArrowUpRight, Clock3, FileText, History, LoaderCircle, ScanSearch, Search, SearchX, X } from 'lucide-react'
import { DocumentPreview } from './DocumentPreview'
import { formatDocumentSource } from './documentSource'
import { channels, cleanFilters, FilterFields, LibraryPicker, modes, reason, StrategyFields } from './SearchControls'
import { searchApi, type Match, type SearchInput, type SearchOutput, type SearchPageProps } from './searchApi'
import './SearchPlayground.css'
import { CompareSearch, TraceChart } from './CompareSearch'

type SearchPlaygroundProps = Required<Pick<SearchPageProps, 'onOpenDocument'>> & SearchPageProps
type Snapshot = { input: SearchInput; output: SearchOutput }
type PictureResult = { records: { documentId:string; fileName:string; indexedVersion:number; similarity:number }[]
  indexed:number; pending:number; failed:number }
type Session = {
  token: string
  initialId?: string
  history: SearchInput[]
  draft: SearchInput
  result?: Snapshot
  order: 'relevance' | 'similarity'
}

// 只保留当前登录会话的页面状态，切换账号时丢弃，不把切片正文写入浏览器存储。
let last: Session | undefined

export function clearSearchSession() {
  last = undefined
}

export function SearchPlayground(props: SearchPlaygroundProps) {
  return <SearchWorkspace key={props.token + (props.initialKnowledgeBaseId || '')} {...props}/>
}

function SearchWorkspace({ token, initialKnowledgeBaseId: initialId, onOpenDocument }: SearchPlaygroundProps) {
  const can = useCan()
  const previewAllowed = can('document:download') && can('document:read')
  const saved = last?.token === token ? last : undefined
  const previous = saved && (!initialId || saved.initialId === initialId) ? saved : undefined
  const [draft, setDraft] = useState<SearchInput>(previous?.draft ?? {
    question: '', knowledgeBaseIds: initialId ? [initialId] : [], strategy: {}, filters: {},
  })
  const [result, setResult] = useState(previous?.result)
  const [order, setOrder] = useState<Session['order']>(previous?.order ?? 'relevance')
  const [history, setHistory] = useState<SearchInput[]>(saved?.history ?? [])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [source, setSource] = useState<Match>()
  const [preview, setPreview] = useState<Match>()
  const [diagnostics, setDiagnostics] = useState(false)
  const [showHistory, setShowHistory] = useState(false)
  const [visual, setVisual] = useState(true)
  const [pictures, setPictures] = useState<(PictureResult & { library:string })>()
  const [picture, setPicture] = useState<PictureResult['records'][number]>()
  const [libraries, setLibraries] = useState<Record<string, string>>({})
  const question = useRef<HTMLTextAreaElement>(null)
  const length = Array.from(draft.question.trim()).length
  const expression = /^expr:/i.test(draft.question)
  const output = result?.output
  const records = output?.records ?? []
  const displayed = order === 'similarity' ? [...records].sort((a, b) => b.similarity - a.similarity) : records
  const hasVectors = output?.libraries.every(l => !l.matches || (l.strategy.mode !== 'KEYWORD' && l.strategy.vectorWeight > 0))

  useEffect(() => {
    last = { token, initialId, history, draft, result, order }
  }, [draft, result, history, order, token, initialId])

  const imageOnly = draft.filters.formats?.length === 2 && draft.filters.formats.includes('PNG') && draft.filters.formats.includes('JPEG')
  async function sampleImage(file:File) {
    if (busy) return
    if (draft.knowledgeBaseIds.length !== 1) { setError('样图检索需要选择一个知识库。'); return }
    if(file.size>12*1024*1024) { setError('查询样图不能大于 12 MiB。'); return }
    const form = new FormData()
    form.set('file',file)
    form.set('knowledgeBaseId',draft.knowledgeBaseIds[0])
    if (draft.strategy.topK) form.set('topK',String(draft.strategy.topK))
    setError('');setBusy(true);setResult(undefined);setPictures(undefined)
    try{
      if(visual) {
        const output=await request<PictureResult>('/knowledge-bases/search/image/appearance',{token,method:'POST',form})
        setPictures({...output,library:draft.knowledgeBaseIds[0]})
        return
      }
      const output=await request<SearchOutput>('/knowledge-bases/search/image',{token,method:'POST',form})
      setOrder('relevance')
      setResult({input:{...draft,question:'样图 · '+file.name},output})
    }catch(err){setError(reason(err))}finally{setBusy(false)}
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (busy) return
    if (!draft.knowledgeBaseIds.length) { setError('请至少勾选一个知识库。'); return }
    if (!length || length > 1200) {
      setError(length ? '检索问题最多 1200 个字符。' : '请输入检索问题。')
      question.current?.focus()
      return
    }
    const input = { ...draft, question: draft.question.trim(), filters: cleanFilters(draft.filters) }
    setError('')
    setBusy(true)
    setResult(undefined)
    setPictures(undefined)
    try {
      const output = await searchApi.search(token, input)
      setResult({ input, output })
      setHistory(items => [input, ...items.filter(item => JSON.stringify(item) !== JSON.stringify(input))].slice(0, 12))
      setOrder('relevance')
    } catch (err) { setError(reason(err)) }
    finally { setBusy(false) }
  }

  return <section className="kb-search" aria-label="知识库检索请求和结果">
    <CompareSearch token={token} draft={draft}/>
    <form className="sl-layout" onSubmit={submit}>
      <aside className="sl-stack">
        <div className="sl-card">
          <LibraryPicker token={token} value={draft.knowledgeBaseIds}
            onLibraries={items => setLibraries(old => ({ ...old, ...Object.fromEntries(items.map(item => [item.id, item.name])) }))}
            onChange={knowledgeBaseIds => setDraft(current => ({ ...current, knowledgeBaseIds,
              filters: { ...current.filters, documentIds: undefined } }))}/>
          <details><summary>文档、标签和时间</summary>
            <FilterFields token={token} ids={draft.knowledgeBaseIds} names={libraries} value={draft.filters}
              onChange={filters => setDraft({ ...draft, filters })}/>
          </details>
        </div>
        <div className="sl-card">
          <div className="sl-spread"><h3>本次检索参数</h3>
            <button className="text-button" type="button" onClick={() => setDraft({ ...draft, strategy: {}, filters: {} })}>恢复继承</button>
          </div>
          <StrategyFields value={draft.strategy} onChange={strategy => setDraft({ ...draft, strategy })}/>
        </div>
      </aside>
      <div className="sl-stack">
        <div className="sl-card">
          <div className="sl-spread"><div className="sl-row"><strong>检索问题</strong>
            <label className="sl-option"><input type="checkbox" checked={expression} onChange={() => {
              setDraft({ ...draft, question: expression ? draft.question.slice(5).trimStart() : 'expr: ' + draft.question })
              question.current?.focus()
            }}/>精确表达式</label>
            <label className="sl-option"><input type="checkbox" checked={!!imageOnly} onChange={()=>setDraft({...draft,filters:{
              ...draft.filters,formats:imageOnly?undefined:['PNG','JPEG']
            }})}/>以文搜图</label></div>
            <button className="text-button" type="button" aria-expanded={showHistory} onClick={() => setShowHistory(!showHistory)}>
              <History size={14}/>历史 ({history.length})
            </button>
          </div>
          {showHistory && <div className="sl-stack sl-scroll">
            {history.length ? history.map((item, i) => <button type="button" key={i} className="sl-text"
              onClick={() => { setDraft(item); setShowHistory(false); setError(''); question.current?.focus() }}>
              {item.question}<br/><small>{item.knowledgeBaseIds.length} 个库 · {item.strategy.mode ? modes[item.strategy.mode] : '继承策略'}</small>
            </button>) : <small>本次登录还没有检索记录。</small>}
            {!!history.length && <button type="button" className="text-button" onClick={() => setHistory([])}>清空历史</button>}
          </div>}
          {expression && <small>保留 expr: 前缀，使用双引号查找短语。示例　&quot;PVE 9&quot; AND (i915 OR vfio-pci) -测试<br/>词项之间默认 AND，支持 NOT、OR 和括号，精确匹配不做同义扩展。</small>}
          <textarea aria-label="检索问题" rows={3} placeholder="输入问题或关键词，按 Ctrl + Enter 检索" value={draft.question} ref={question}
            onChange={e => setDraft({ ...draft, question: e.target.value })}
            onKeyDown={event => {
              if (event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.nativeEvent.isComposing) {
                event.preventDefault()
                event.currentTarget.form?.requestSubmit()
              }
            }}/>
          <div className="sl-spread">
            <small>{length} / 1200</small>
            <button type="submit" className="button primary" disabled={busy} title="Ctrl + Enter">
              {busy ? <LoaderCircle className="spin" size={16}/> : <Search size={16}/>}{busy ? '检索中' : '开始检索'}
            </button>
          </div>
          {can('document:upload')&&<details>
            <summary>以图搜图</summary>
            <label>匹配依据<select value={visual?'visual':'meaning'} onChange={e=>setVisual(e.target.value==='visual')}>
              <option value="visual">外观相似 · 本地特征向量</option>
              {can('document:ocr')&&<option value="meaning">语义相关 · 图像描述和 OCR</option>}
            </select></label>
            <small>{visual?'比较已发布图片的色彩和构图。样图仅在本地处理，使用单库和本次条数，忽略文本筛选。':
              '按库内图像描述或 OCR 识别结果检索图片。沿用库内配置和本次条数，计入识别与检索额度。样图不入库，识别文本可能参与检索统计。'}</small>
            {draft.knowledgeBaseIds.length!==1&&<small>请先勾选一个知识库。</small>}
            <label>选择一张 PNG 或 JPEG 后立即检索
              <input type="file" accept="image/png,image/jpeg" disabled={busy||draft.knowledgeBaseIds.length!==1}
                onChange={e=>{const file=e.target.files?.[0];e.target.value='';if(file)void sampleImage(file)}}/>
            </label>
          </details>}
          {error && <p role="alert">{error}</p>}
        </div>
        <section className="sl-stack" aria-label="检索结果" aria-busy={busy}>
          <div className="sl-card">
            <div className="sl-spread">
              <h2>检索结果 {output && <small> · {records.length} 条命中</small>}</h2>
              {output && <div className="sl-row">
                <Clock3 size={14}/><span>{output.elapsedMs} ms</span><span className="sl-muted">
                  {{ HIT: '缓存命中', MISS: '缓存未命中', SKIPPED: '未使用缓存', ERROR: '缓存异常' }[output.cache]}
                </span>
                <button className="text-button" type="button" aria-expanded={diagnostics} onClick={() => setDiagnostics(!diagnostics)}>检索诊断</button>
              </div>}
            </div>
            {output && result && <div className="sl-spread">
              <p className="kb-search-query" title={result.input.question}>{result.input.question}</p>
              {records.length > 1 && hasVectors && <div className="kb-search-sort">
                <select aria-label="结果排序" value={order} onChange={e => setOrder(e.target.value as Session['order'])}>
                  <option value="relevance">综合相关性</option>
                  <option value="similarity">向量相似度</option>
                </select>
              </div>}
            </div>}
            {diagnostics && output && <SearchDiagnostics output={output}/>}
            {pictures&&<div className="sl-stack">
              <small>{libraries[pictures.library]} · 本地图片外观向量 · 已就绪 {pictures.indexed} 张，等待处理 {pictures.pending} 张，失败 {pictures.failed} 张</small>
              {!pictures.records.length&&<div className="sl-note">暂无可匹配的图片。请确认库内有已发布的 PNG 或 JPEG，并等待外观索引完成。</div>}
              {pictures.records.map(item=><div className="sl-spread sl-note" key={item.documentId}>
                <span>{item.fileName} · 第 {item.indexedVersion} 版</span>
                <div className="sl-row"><strong>外观相似度 {item.similarity.toFixed(3)}</strong>
                  {previewAllowed&&<button type="button" className="text-button" onClick={()=>setPicture(item)}>预览原图</button>}
                  {can('document:read')&&<button type="button" className="text-button" onClick={()=>onOpenDocument(pictures.library,item.documentId,0)}>查看来源</button>}
                </div>
              </div>)}
            </div>}
            {!pictures&&!records.length && <div className="kb-search-state" role="status">
              {busy ? <LoaderCircle className="spin" size={24}/> : output ? <SearchX size={26}/> : <ScanSearch size={26}/>}
              <strong>{busy ? '正在检索文档切片' : output ? '未命中文档切片' : '等待检索'}</strong>
              <p>{output ? '可在检索诊断中检查各库状态，或放宽筛选和相关性门槛。' : '选择知识库，输入问题后按 Ctrl + Enter 检索。'}</p>
            </div>}
          </div>
          {result && displayed.map((match, i) => {
            const strategy = output?.libraries.find(l => l.knowledgeBaseId === match.knowledgeBaseId)?.strategy
            return <article key={match.chunkId} className="sl-card">
              <div className="sl-spread">
                <div className="sl-row"><FileText size={16}/><h3>{i + 1}. {match.fileName}</h3></div>
                <div className="sl-row">
                  <strong className="sl-success">相关性 {match.score.toFixed(3)}</strong>
                  {strategy?.mode !== 'KEYWORD' && !!strategy?.vectorWeight && <small>向量 {match.similarity.toFixed(3)}</small>}
                </div>
              </div>
              <small>{[match.knowledgeBaseName, formatDocumentSource(match), '切片 ' + (match.chunkIndex + 1)].filter(Boolean).join(' · ')}</small>
              <p className="kb-search-content"><Highlighted text={match.content} query={result.input.question}/></p>
              {match.scoreDetails && <details>
                <summary>得分明细 {match.scoreDetails.action === 'PIN' ? '· 人工置顶' : match.scoreDetails.action === 'DEMOTE' ? '· 人工降权' : ''}</summary>
                <div className="sl-row">{(Object.entries({
                  向量:match.scoreDetails.vector, 正文:match.scoreDetails.keyword, 标题:match.scoreDetails.title,
                  名次融合:match.scoreDetails.rankFusion, 标题奖励:match.scoreDetails.titleBonus,
                  模型重排:match.scoreDetails.model, 人工干预:match.scoreDetails.manual,
                })).filter(([,v])=>!!v).map(([k,v])=><span className="sl-note" key={k}>{k} {v>=0?'+':''}{v.toFixed(4)}</span>)}</div>
                <small>分项已按权重折算，合计为综合相关性。检索诊断中可查看过滤和去重统计。</small>
              </details>}
              <div className="sl-spread">
                <div className="sl-row">{Object.entries(match.ranks).map(([key, rank]) =>
                  <small key={key}>{channels[key]} #{rank}</small>)}</div>
                <div className="sl-row">
                  {match.outdated&&<small className="care-label">命中 v{match.indexedVersion} · 最新 v{match.latestVersion}</small>}
                  {previewAllowed && <button className="text-button" type="button" onClick={() => setPreview(match)}>预览原文</button>}
                  <button className="button secondary" type="button" onClick={() => setSource(match)}>查看来源<ArrowUpRight size={14}/></button>
                </div>
              </div>
            </article>
          })}
        </section>
      </div>
    </form>
    {previewAllowed && pictures && picture && <DocumentPreview token={token} knowledgeBaseId={pictures.library}
      documentId={picture.documentId} version={picture.indexedVersion} onClose={()=>setPicture(undefined)}/>}
    {source && result && <SourceDrawer match={source} query={result.input.question} onClose={() => setSource(undefined)}
      open={() => onOpenDocument(source.knowledgeBaseId, source.documentId, source.chunkIndex)}
      preview={() => setPreview(source)}/>}
    {previewAllowed && preview && <DocumentPreview token={token} knowledgeBaseId={preview.knowledgeBaseId} documentId={preview.documentId} version={preview.indexedVersion}
      pageNumber={preview.pageNumber} cellRange={preview.cellRange} sheetName={preview.sheetName}
      highlight={preview.content} onClose={() => setPreview(undefined)}/>}
  </section>
}

function Highlighted({ text, query }: { text: string; query: string }) {
  const words = query.match(/[\p{Script=Han}]+|[\p{L}\p{N}_.-]+/gu) ?? []
  const terms = new Set<string>()
  for (const word of words) {
    const chars = Array.from(word)
    if (chars.length <= 64) terms.add(word)
    if (/\p{Script=Han}/u.test(word)) for (let i = 1; i < chars.length && terms.size < 80; i++) {
      terms.add(chars[i - 1] + chars[i])
    }
    if (terms.size >= 80) break
  }
  if (!terms.size) return text
  const pattern = Array.from(terms, t => t.replaceAll('.', '\\.')).sort((a, b) => b.length - a.length).join('|')
  return text.split(new RegExp('(' + pattern + ')', 'giu')).map((part, i) => i % 2 ? <mark key={i}>{part}</mark> : part)
}

function SearchDiagnostics({ output }: { output: SearchOutput }) {
  return <div className="sl-stack">
    <small>请求标识 {output.requestId}</small>
    {output.libraries.map(lib => <div key={lib.knowledgeBaseId} className="sl-note">
      <strong>{lib.name}</strong> · {{ EMPTY: '无已发布索引', NO_MATCH: '未命中', HIT: '命中 ' + lib.matches + ' 条' }[lib.status]}
      <br/><small>{modes[lib.strategy.mode]} · Top {lib.strategy.topK} · 最低 {lib.strategy.minScore} · {lib.strategy.rerankModel}
        {' · '}向量 / 正文 / 标题权重 {lib.strategy.vectorWeight} / {lib.strategy.keywordWeight} / {lib.strategy.titleWeight}
        {' · '}上下文 ±{lib.strategy.contextWindow} · {lib.strategy.deduplicate ? '去重' : '保留重复'}</small>
    </div>)}
    {output.cache === 'HIT' && <small>本次复用缓存，下表为缓存生成时的召回统计。</small>}
    <TraceChart output={output}/>
    {!!output.diagnostics.length && <div className="sl-table"><table>
      <thead><tr><th>通道</th><th>知识库 / 模型</th><th>候选</th><th>召回</th><th>问题向量</th></tr></thead>
      <tbody>{output.diagnostics.map((item, i) => <tr key={i}>
        <td data-title="通道">{channels[item.channel]}</td><td data-title="知识库 / 模型">{output.libraries.filter(lib => item.knowledgeBaseIds.includes(lib.knowledgeBaseId))
          .map(lib => lib.name).join('、')}<small>{item.model} · v{item.inputVersion}</small></td>
        <td data-title="候选">{item.count}</td><td data-title="召回">{item.elapsedMs.toFixed(2)} ms</td>
        <td data-title="问题向量">{item.embeddingMs ? item.embeddingMs.toFixed(2) + ' ms' : '—'}</td>
      </tr>)}</tbody>
    </table></div>}
  </div>
}

function SourceDrawer({ match, query, onClose, open, preview }: {
  match: Match; query: string; onClose: () => void; open: () => void; preview: () => void
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const can = useCan()
  useEffect(() => {
    const element = ref.current
    element?.showModal()
    return () => element?.close()
  }, [])
  return <dialog ref={ref} className="kb-search-drawer" aria-label="切片来源" onCancel={onClose}
    onClick={e => { if (e.currentTarget === e.target) onClose() }}>
    <div className="sl-card">
      <div className="sl-spread"><h2>切片来源</h2><button className="icon-button" onClick={onClose} aria-label="关闭"><X size={18}/></button></div>
      <h3>{match.fileName}</h3>
      <small>{[match.knowledgeBaseName, formatDocumentSource(match)].filter(Boolean).join(' · ')}</small>
      {can('document:read') && <div className="sl-row">
        {can('document:download') && <button className="button primary" onClick={preview}>预览原文</button>}
        {can('chunk:read') && <button className="button secondary" onClick={open}>定位到文档切片</button>}</div>}
      {[match, ...match.context].sort((a, b) => a.chunkIndex - b.chunkIndex).map(chunk => (
        <section key={chunk.chunkId} className="sl-note">
          <strong>切片 {chunk.chunkIndex + 1} {chunk.chunkId === match.chunkId && '· 命中'}</strong>
          <p className="kb-search-content"><Highlighted text={chunk.content} query={query}/></p>
        </section>
      ))}
      <small>文档 {match.documentId}<br/>切片 {match.chunkId}</small>
    </div>
  </dialog>
}

export default SearchPlayground
