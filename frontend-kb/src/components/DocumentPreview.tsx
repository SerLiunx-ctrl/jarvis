import { lazy, memo, Suspense, useEffect, useRef, useState, type ReactNode } from 'react'
import { ChevronLeft, ChevronRight, Download, LoaderCircle, ZoomIn, ZoomOut } from 'lucide-react'
import { useCan } from '../access'
import { Pager, message } from './WorkspaceReports'
import { api, request, type DocumentFormat, type KnowledgeDocumentChunkResponse as Piece, type PageResult } from '../api'
import { Modal } from './Dialogs'
import { SpreadsheetPreview } from './SpreadsheetPreview'
import './DocumentPreview.css'

const MarkdownPreview = lazy(() => import('./MarkdownPreview'))
const PdfPreview = lazy(() => import('./PdfPreview'))

interface PreviewProps {
  token: string
  fileId?: string
  knowledgeBaseId?: string
  documentId?: string
  version?: number
  highlight?: string | null
  pageNumber?: number | null
  sheetName?: string | null
  cellRange?: string | null
  onClose: () => void
}

type FileView = {
  id: string
  name: string
  format: DocumentFormat
  url?: string
  text?: string
  blocks?: { headingLevel: number; content: string }[]
}

const loading = <div className="pv-loading" role="status"><LoaderCircle className="spin" size={20}/>正在读取原文…</div>

export function DocumentPreview(props: PreviewProps) {
  return <Modal wide title="原文预览" onClose={props.onClose}>
    <PreviewBody key={(props.fileId ?? props.documentId ?? '')+props.version} {...props} />
  </Modal>
}

function PreviewBody({ token, fileId, knowledgeBaseId, documentId, version, highlight:hit, pageNumber:originPage, sheetName, cellRange }: PreviewProps) {
  const allowed=useCan()('chunk:read')
  const [show,setShow]=useState(true)
  const [pieces,setPieces]=useState<PageResult<Piece>>()
  const [piecePage,setPiecePage]=useState(1)
  const [selected,setSelected]=useState<Piece>()
  const [pieceError,setPieceError]=useState('')
  const [compatible,setCompatible]=useState(false)
  const [overlapLimit,setOverlapLimit]=useState(0)
  const visible=!!knowledgeBaseId&&!!documentId&&allowed&&compatible
  const highlight=selected?.content??hit
  const pageNumber=selected?.pageNumber??originPage
  const original=(id:string)=>version&&documentId&&knowledgeBaseId?
    request<Blob>('/workspace/original',{token,binary:true,query:{version,documentId,knowledgeBaseId}}):api.downloadFile(token,id)
  useEffect(()=>{
    if(!visible||!show)return
    let live=true
    setPieceError('')
    api.listChunks(token,knowledgeBaseId!,documentId!,{page:piecePage,size:12}).then(list=>{
      if(live)setPieces(list)
    }).catch(e=>{if(live)setPieceError(message(e))})
    return()=>{live=false}
  },[token,visible,show,knowledgeBaseId,documentId,piecePage])
  const [file, setFile] = useState<FileView>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [page, setPage] = useState(pageNumber ?? 1)
  const [scanPage, setScanPage] = useState<number>()
  const [total, setTotal] = useState(0)
  const [zoom, setZoom] = useState(1)
  const [attempt, setAttempt] = useState(0)
  const body = useRef<HTMLDivElement>(null)
  const [headings, setHeadings] = useState<HTMLElement[]>([])
  const [section, setSection] = useState(0)

  useEffect(() => {
    let current = true
    let url: string | undefined
    async function load() {
      setError('')
      const item = fileId ? await api.getFile(token, fileId)
        : await api.getDocument(token, knowledgeBaseId!, documentId!)
      const id = 'fileId' in item ? item.fileId : item.id
      if(current&&'fileId'in item){
        setCompatible(!!item.indexedAt && item.indexedVersion===(version??item.latestVersion) && item.reviewState!=='ARCHIVED')
        setOverlapLimit(item.chunkOverlapCharacters||0)
      }
      const data: FileView = { id, name: item.fileName, format: item.format }
      if (['DOCX','DOC','PPTX','PPT'].includes(item.format)) {
        const response = await request<Pick<FileView, 'blocks'>>('/files/preview/word', { token, query: { fileId: id, version } })
        data.blocks = response.blocks
      } else if (item.format !== 'XLS' && item.format !== 'XLSX') {
        const blob = await original(id)
        if (!current) return
        if (['TXT','MARKDOWN','HTML','JSON','CSV','XML'].includes(item.format)) {
          data.text = new TextDecoder('utf-8', { fatal: true }).decode(await blob.arrayBuffer())
        } else {
          const mime = item.format === 'PDF' ? 'application/pdf' : item.format === 'PNG' ? 'image/png' : 'image/jpeg'
          url = URL.createObjectURL(blob.slice(0, blob.size, mime))
          data.url = url
        }
      }
      if (current) setFile(data)
    }
    load().catch(e => {
      if (current) setError(e instanceof TypeError ? '文件不是有效的 UTF-8 文本' : e.message || '原文读取失败')
    })
    return () => {
      current = false
      if (url) URL.revokeObjectURL(url)
    }
  }, [token, fileId, knowledgeBaseId, documentId, attempt])

  useEffect(() => {
    const container = body.current
    if (!container || !file) return
    const update = () => {
      if (file.format === 'MARKDOWN' || file.blocks) {
        const next = Array.from(container.querySelectorAll<HTMLElement>('h1,h2,h3,h4,h5,h6'))
        setHeadings(last => last.length === next.length && last.every((item, i) => item === next[i]) ? last : next)
      }
      if (highlight && (file.format !== 'PDF' || page === (pageNumber ?? 1))) highlightPassage(container, highlight)
    }
    const observer = new MutationObserver(update)
    observer.observe(container, { childList: true, subtree: true })
    update()
    return () => {
      observer.disconnect()
      CSS.highlights?.delete('jarvis-source')
    }
  }, [file, highlight, page, pageNumber])

  async function download() {
    if (!file) return
    setBusy(true)
    try {
      const anchor = document.createElement('a')
      anchor.href = file.url ?? URL.createObjectURL(await original(file.id))
      anchor.download = file.name
      anchor.click()
      if (!file.url) setTimeout(() => URL.revokeObjectURL(anchor.href), 1000)
    } catch (e) {
      setError(e instanceof Error ? e.message : '下载失败')
    } finally {
      setBusy(false)
    }
  }

  const sheet = file?.format === 'XLS' || file?.format === 'XLSX'
  const pdf = file?.format === 'PDF'
  return <section className="pv-root">
    <header className="pv-bar">
      <h2 title={file?.name}>{file?.name || '原文预览'}</h2>
      {version&&<small className="care-label">原件 v{version}</small>}
      {visible&&<button className="button secondary" aria-pressed={show} onClick={()=>setShow(v=>!v)}>{show?'隐藏切片':'显示切片'}</button>}
      {file?.url && <>
        {pdf && <div className="pv-tools">
          <button className="icon-button" aria-label="上一页" disabled={page <= 1} onClick={() => setPage(page - 1)}>
            <ChevronLeft size={17}/></button>
          <input type="number" aria-label="跳到页码" min={1} max={total || undefined} value={page}
            onChange={e => setPage(Math.max(1, Math.min(total || 1, Number(e.target.value))))}/> / {total || '…'}
          <button className="icon-button" aria-label="下一页" disabled={page >= total} onClick={() => setPage(page + 1)}>
            <ChevronRight size={17}/></button>
        </div>}
        <div className="pv-tools">
          <button className="icon-button" aria-label="缩小" disabled={zoom <= .5} onClick={() => setZoom(zoom - .25)}><ZoomOut size={17}/></button>
          {Math.round(zoom * 100)}%
          <button className="icon-button" aria-label="放大" disabled={zoom >= 3} onClick={() => setZoom(zoom + .25)}><ZoomIn size={17}/></button>
        </div>
      </>}
      {file && <button className="button secondary" disabled={busy} onClick={download}><Download size={15}/>下载</button>}
    </header>
    {error && <p role="alert" className="form-error">{error} {!file && <button className="button secondary"
      onClick={() => setAttempt(value => value + 1)}>重试</button>}</p>}
    {!file && !error && loading}
    <div className="care-reader">
    {file && (sheet ? <SpreadsheetPreview key={selected?.id} token={token} fileId={file.id} version={version} sheetName={selected?.sheetName??sheetName} cellRange={selected?.cellRange??cellRange}/>
      : <div className="pv-layout">
        {!!headings.length && <nav aria-label="原文目录"><strong>目录</strong>
          {headings.map((heading, i) => <button key={i} style={{ paddingLeft: `${Number(heading.tagName[1]) * 10}px` }}
            aria-current={section === i ? 'location' : undefined}
            onClick={() => {
              setSection(i)
              heading.scrollIntoView({ block: 'start', behavior: 'smooth' })
            }}>{heading.innerText}</button>)}
        </nav>}
        <main className="pv-scroll">
          {highlight && (!pdf || page === (pageNumber ?? 1)) && <details className="pv-hit"
            open={file.format === 'PNG' || file.format === 'JPEG' || scanPage === page || !CSS.highlights}>
            <summary>检索命中内容</summary><mark>{highlight}</mark>
          </details>}
          {highlight && pdf && page !== pageNumber && pageNumber && pageNumber <= total &&
            <button className="button secondary pv-origin" onClick={() => setPage(pageNumber)}>返回命中页（第 {pageNumber} 页）</button>}
          <div ref={body} className="pv-page">
            <Suspense fallback={loading}>
              {pdf && <PdfPreview url={file.url!} page={page} zoom={zoom} onScan={setScanPage} onTotal={count => {
                setTotal(count)
                setPage(n => Math.min(count, n))
              }} />}
              {(file.format === 'PNG' || file.format === 'JPEG') && <img alt={file.name} src={file.url} style={{width: `${zoom * 100}%`}}/>}
              {file.format === 'MARKDOWN' && <MarkdownPreview text={file.text!} />}
              {['TXT','HTML','JSON','CSV','XML'].includes(file.format) && <article className="pv-paper pv-plain">{file.text}</article>}
              {file.blocks && <WordBody blocks={file.blocks}/>}
            </Suspense>
          </div>
        </main>
      </div>)}
    {visible&&show&&<aside className="care-pieces" aria-label="原文切片">
      <header><b>切片 · {pieces?.total??'…'}</b><small>浅色标记与上片重叠的原文</small></header>
      {pieceError&&<p role="alert">{pieceError}</p>}
      {pieces?.records.map((chunk,i)=>{
        const before=pieces.records[i-1]
        const n=before&&before.chunkIndex===chunk.chunkIndex-1?overlap(before.content,chunk.content,overlapLimit):0
        return <button key={chunk.id} type="button" aria-pressed={selected?selected.id===chunk.id:!!hit&&chunk.content===hit}
          onClick={()=>{setSelected(chunk);if(chunk.pageNumber)setPage(chunk.pageNumber)}}>
          <b>#{chunk.chunkIndex+1} {chunk.pageNumber?' · 第 '+chunk.pageNumber+' 页':chunk.cellRange||chunk.headingPath}</b>
          <span>{n>0&&<mark>{chunk.content.slice(0,n)}</mark>}{chunk.content.slice(n)}</span>
        </button>
      })}
      {pieces&&<Pager {...pieces} setPage={setPiecePage}/>}
    </aside>}
    </div>
  </section>
}

function overlap(before:string,current:string,limit:number){
  const left=Array.from(before).slice(-Math.min(2048,limit)).join('')
  // 前缀函数取上一片末尾和当前片开头共有的最长文本。
  const text=current.slice(0,left.length)+'\0'+left
  const lens=new Uint32Array(text.length)
  for(let i=1,j=0;i<text.length;i++){
    while(j>0&&text[i]!==text[j])j=lens[j-1]
    if(text[i]===text[j])j++
    lens[i]=j
  }
  return limit?lens[text.length-1]:0
}

const WordBody = memo(function WordBody({ blocks }: { blocks: NonNullable<FileView['blocks']> }) {
  const contents: ReactNode[] = []
  let rows: string[][] = []
  function flushRows() {
    if (!rows.length) return
    contents.push(<table key={contents.length}><tbody>
      {rows.map((row, index) => <tr key={index}>{row.map((cell, column) =>
        <td key={column}>{cell}</td>)}</tr>)}
    </tbody></table>)
    rows = []
  }
  for (const block of blocks) {
    if (!block.headingLevel && block.content.includes('\t')) {
      rows.push(block.content.split('\t'))
      continue
    }
    flushRows()
    const Tag = (block.headingLevel ? `h${Math.min(6, block.headingLevel)}` : 'p') as 'h1' | 'p'
    contents.push(<Tag key={contents.length}>{block.content}</Tag>)
  }
  flushRows()
  return <article className="pv-paper pv-plain">
    {contents.length ? contents : <p>此 Word 文件没有可预览的正文。</p>}
  </article>
})

// 用浏览器范围高亮跨节点、换行或 Markdown 里夹有格式的原文，保持正文 DOM 不变。
function highlightPassage(container: HTMLElement, passage: string) {
  const clean = (s: string) => s.toLowerCase().replace(/[\s*#_\x60~>|-]/g, '')
  const wanted = clean(passage)
  if (!wanted) return
  const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT)
  const nodes: { node: Text; start: number; end: number }[] = []
  let text = ''
  while (walker.nextNode()) {
    const node = walker.currentNode as Text
    const start = text.length
    text += clean(node.data)
    if (text.length > start) nodes.push({ node, start, end: text.length })
  }
  let start = text.indexOf(wanted)
  let length = wanted.length
  if (start < 0) {
    length = Math.min(28, wanted.length)
    for (let i = 0; i + length <= Math.min(wanted.length, 500); i += 12) {
      start = text.indexOf(wanted.slice(i, i + length))
      if (start >= 0) break
    }
  }
  if (start < 0) return
  const first = nodes.find(n => start < n.end)!
  const last = nodes.find(n => start + length <= n.end)!
  const offset = (node: Text, count: number) => {
    let i = 0
    while (i < node.length && count > 0) count -= clean(node.data[i++]).length
    return i
  }
  const range = new Range()
  range.setStart(first.node, offset(first.node, start - first.start))
  range.setEnd(last.node, offset(last.node, start + length - last.start))
  if (CSS.highlights) CSS.highlights.set('jarvis-source', new Highlight(range))
  const scroll = container.closest('.pv-scroll')
  if (scroll) scroll.scrollTop += range.getBoundingClientRect().top - scroll.getBoundingClientRect().top - scroll.clientHeight / 3
}
