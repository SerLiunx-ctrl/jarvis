import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Blocks, BookOpen, Boxes, ClipboardCheck, FileClock, Layers3, Network, Plus, RefreshCw, Settings2 } from 'lucide-react'
import { api, request, type KnowledgeBaseResponse, type KnowledgeDocumentResponse, type PageResult } from '../api'
import { Modal } from './Dialogs'
import { EmbeddingChoice } from './ModelChoices'
import { ApplicationCalls } from './ApplicationCalls'
import { DataSourcesPanel } from './DataSourcesPanel'
import { SearchStrategy } from './SearchStrategy'
import { SearchEvaluation } from './SearchEvaluation'
import { KnowledgeGraph } from './KnowledgeGraph'
import { DocumentPreview } from './DocumentPreview'
import { Pager, message, type Job } from './WorkspaceReports'
import { formatDocumentSource } from './documentSource'
import { InsightsPanel } from './InsightsPanel'
import { LibraryIntelligence } from './ModelsPanel'
import { CollaborationPanel } from './CollaborationPanel'
import { VersionPanel } from './VersionPanel'
import { History, HeartPulse, UsersRound, Table2, LayoutDashboard } from 'lucide-react'
import { useCan } from '../access'

import { RetrievalTuning } from './RetrievalTuning'
import { ProcessingPanel } from './ProcessingPanel'
import { PublicationPanel } from './PublicationPanel'

const tabs = [
  ['overview', '概览', LayoutDashboard], ['documents', '文档管理', BookOpen], ['processing','解析流水线',Blocks], ['publication','审核发布',ClipboardCheck], ['chunks', '切片管理', Layers3], ['strategy', '检索配置', Settings2],
  ['tuning','检索调优',Settings2], ['evaluations', '检索评测', ClipboardCheck], ['graph', '知识图谱', Network], ['sources', '数据源', Boxes],
  ['table', '表格查询', Table2], ['health', '健康度', HeartPulse], ['versions','版本',History],
  ['permissions','权限',UsersRound],
  ['calls', '调用记录', FileClock],
] as const
const rebuildPath='/knowledge-bases/rebuild'
const managePath='/knowledge-bases/documents/chunks/manage'

export function LibraryTools({overview,token,library,children,onOpenDocument,onChanged,selectedTab,onTab}:{
  overview: ReactNode
  selectedTab: string | null
  onTab: (tab: string) => void
  token:string; library:KnowledgeBaseResponse; children:ReactNode; onChanged:()=>void
  onOpenDocument:(kb:string,id:string,index?:number)=>void
}) {
  const can = useCan()
  const allowed = {
    processing:can('kb:processing'), publication:can('kb:review') && can('document:read'), tuning:can('kb:tuning'),
    overview:true, table:can('kb:table') && can('document:read') && can('kb:search'), health:can('kb:health') && can('document:read'),
    versions:can('kb:versions') || can('kb:transfer'), permissions:can('collaboration:use'),
    documents: can('document:read'), chunks: can('chunk:read') && can('document:read'), strategy: can('kb:strategy'),
    evaluations: can('kb:evaluate'), graph: can('kb:graph'), sources: can('source:manage'), calls: can('application:manage'),
  }
  const available = tabs.filter(([key]) => allowed[key])
  const tab = available.find(([key]) => key === (selectedTab || 'documents'))?.[0] ?? available[0]?.[0]
  const tabBar = useRef<HTMLElement>(null)
  useEffect(()=>{
    const bar=tabBar.current
    const selected=bar?.querySelector<HTMLElement>('button[aria-pressed="true"]')
    if(!bar || !selected)return
    function reveal(){
      if(!bar || !selected || bar.scrollWidth<=bar.clientWidth)return
      const bounds=bar.getBoundingClientRect()
      const active=selected.getBoundingClientRect()
      if(active.left<bounds.left || active.right>bounds.right){
        bar.scrollLeft+=active.left-bounds.left-(bounds.width-active.width)/2
      }
    }
    reveal()
    const observer=new ResizeObserver(reveal)
    observer.observe(bar)
    return ()=>observer.disconnect()
  },[tab])
  const [rebuilding,setRebuilding]=useState(false)
  const [job,setJob]=useState<Job>()
  const [issue,setIssue]=useState('')
  const active=job?.status==='PROCESSING'||job?.status==='PENDING'
  const [refresh,setRefresh]=useState(0)
  const id=library.id
  useEffect(()=>{
    if(!can('kb:rebuild'))return
    let live=true
    let waitingForPublication = refresh > 0
    let timer:number|undefined
    async function load() {
      try {
        const recent=await request<PageResult<Job>>(rebuildPath,{token,query:{knowledgeBaseId:id,size:1}})
        if(!live)return
        const value=recent.records[0]
        setJob(value);setIssue('')
        if(value?.status==='PENDING'||value?.status==='PROCESSING') {
          waitingForPublication = true
          timer=window.setTimeout(load,30000)
        } else if (value?.status==='READY' && waitingForPublication) onChanged()
      } catch(e){if(live)setIssue(message(e))}
    }
    void load()
    return ()=>{live=false;clearTimeout(timer)}
  },[token,id,refresh])
  const props = { token, initialKnowledgeBaseId: id, onOpenDocument: allowed.chunks ? onOpenDocument : undefined }
  return <>
    <div className="ws-tabbar">
      <nav aria-label="知识库功能" className="ws-tabs" ref={tabBar}>
        {available.map(([key,title,Icon])=><button key={key} aria-pressed={tab===key} onClick={()=>onTab(key)}>
          <Icon size={15}/>{title}</button>)}
      </nav>
      {can('kb:rebuild') && <button className="button secondary" disabled={active} onClick={()=>setRebuilding(true)}>
        <RefreshCw size={15} className={active?'spin':''}/>整库重建</button>}
    </div>
    {issue&&<p className="ws-error">{issue}</p>}
    {job&&(active||job.status==='FAILED')&&<div className="ws-job ws-row">
      <strong>{active?'构建新索引':'上次重建失败'}</strong>
      <span>{job.model} · {job.dimensions} 维</span>
      {active?<><progress value={job.processed} max={job.total}/>{job.processed} / {job.total} 份</>:<span>{job.error}</span>}
      <small>当前索引保持不变</small>
      <button className="text-button" onClick={()=>setRefresh(x=>x+1)}>刷新进度</button>
    </div>}
    {tab==='overview' && overview}
    {tab==='publication' && <PublicationPanel key={id} token={token} knowledgeBaseId={id} onChanged={onChanged}/>}
    {tab==='processing' && <ProcessingPanel key={id} token={token} knowledgeBaseId={id} onChanged={onChanged}/>}
    {tab==='tuning' && <RetrievalTuning key={id} token={token} knowledgeBaseId={id}/>}
    {tab==='documents' && <>{overview}{children}</>}
    {tab==='versions' && <VersionPanel token={token} knowledgeBaseId={id} onChanged={onChanged}/>}
    {tab==='permissions' && <CollaborationPanel token={token} knowledgeBaseId={id}/>}
    {(tab==='table' || tab==='health' || (tab==='graph' && can('document:read'))) && <InsightsPanel onChanged={onChanged} onOpenDocument={props.onOpenDocument} key={tab} token={token} knowledgeBaseId={id} tab={tab}/>}
    {tab==='chunks' && <ChunkManager token={token} libraryId={id} onChanged={onChanged}/>}
    {tab==='strategy' && <><LibraryIntelligence token={token} knowledgeBaseId={id}/><SearchStrategy {...props}/></>}
    {tab==='evaluations' && <SearchEvaluation {...props}/>}
    {tab==='graph' && <KnowledgeGraph {...props}/>}
    {tab==='sources' && <DataSourcesPanel token={token} knowledgeBaseId={id} onSynced={onChanged}/>}
    {tab==='calls' && <ApplicationCalls token={token} knowledgeBaseId={id}/>}
    {rebuilding && can('kb:rebuild') && <RebuildDialog token={token} library={library} close={()=>setRebuilding(false)}
      submitted={data=>{setJob(data);setRefresh(v=>v+1);setRebuilding(false)}}/>}
  </>
}

export function RebuildDialog({token,library,close,submitted}:{
  token:string;library:KnowledgeBaseResponse;close:()=>void;submitted:(data:Job)=>void
}){
  const [provider,setProvider]=useState<string>(library.embeddingProvider)
  const [model,setModel]=useState(library.embeddingModel)
  const [dims,setDims]=useState(String(library.embeddingDimensions))
  const [size,setSize]=useState(String(library.chunkSizeCharacters))
  const [overlap,setOverlap]=useState(String(library.chunkOverlapCharacters))
  const [reset,setReset]=useState(false)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  async function submit(){
    setBusy(true);setError('')
    try{
      submitted(await request<Job>(rebuildPath,{token,method:'POST',json:{
        knowledgeBaseId:library.id,embeddingProvider:provider,embeddingModel:model.trim(),embeddingDimensions:Number(dims),
        chunkSizeCharacters:Number(size),chunkOverlapCharacters:Number(overlap),resetChunking:reset}}))
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <Modal title="整库重建" wide onClose={()=>{if(!busy)close()}}>
    <h2>整库重建</h2><p className="modal-lead">当前使用 {library.embeddingModel} · {library.embeddingDimensions} 维。全部文档构建成功后再切换，期间请勿修改文档和库配置。</p>
    <form className="modal-form" onSubmit={e=>{e.preventDefault();void submit()}}>
      <EmbeddingChoice token={token} provider={provider} model={model} dimensions={dims} onPick={value=>{
        setProvider(value.provider); setModel(value.name); setDims(String(value.dimensions))
      }}/>
      <label>供应商<select value={provider} onChange={e=>setProvider(e.target.value)}><option value="ollama">Ollama</option><option value="openai-compatible">OpenAI 兼容</option></select></label>
      <div className="ws-fields"><label>目标模型<input required value={model} onChange={e=>setModel(e.target.value)}/></label>
        <label>向量维度<input required type="number" min={1} max={16000} value={dims} onChange={e=>setDims(e.target.value)}/></label></div>
      {provider==='ollama'&&<div className="ws-row"><span>快捷填入</span>
        {['bge-m3','nomic-embed-text'].map((m,i)=><button className="text-button" type="button" key={m}
          onClick={()=>{setModel(m);setDims(i?'768':'1024')}}>{m}</button>)}</div>}
      <div className="ws-fields"><label>默认切片长度<input type="number" min={1} required value={size} onChange={e=>setSize(e.target.value)}/></label>
        <label>默认重叠长度<input type="number" min={0} max={Number(size)-1} required value={overlap} onChange={e=>setOverlap(e.target.value)}/></label></div>
      <label className="ws-check"><input type="checkbox" checked={reset} onChange={e=>setReset(e.target.checked)}/>使用以上参数重新切分已有文档</label>
      <small>默认沿用每份文档的切片设置。人工维护过的文档始终保留切片正文和启用状态。</small>
      {error&&<div className="ws-error" role="alert">{error}</div>}
      <div className="modal-actions"><button type="button" className="button secondary" disabled={busy} onClick={close}>取消</button>
        <button className="button primary" disabled={busy||!model.trim()}>提交重建</button></div>
    </form>
  </Modal>
}

type Piece = {id:string;chunkIndex:number;content:string;headingPath:string|null;disabled:boolean;
  pageNumber?:number;sheetName?:string;cellRange?:string}
type Editor={revision:string;curated:boolean;chunks:PageResult<Piece>}
const actions={ADD:'新增切片', EDIT:'编辑切片', MERGE:'合并下一片',DELETE:'删除', DISABLE:'禁用',ENABLE:'启用',EMBED:'重新向量化',RESET:'恢复自动切分'}
type Action=keyof typeof actions
function ChunkManager({token,libraryId,onChanged}:{token:string;libraryId:string;onChanged:()=>void}) {
  const [docs,setDocs]=useState<PageResult<KnowledgeDocumentResponse>>()
  const [docPage,setDocPage]=useState(1)
  const [docName,setDocName]=useState('')
  const [docId,setDocId]=useState('')
  const [error,setError]=useState('')
  const [tick,setTick]=useState(0)
  useEffect(()=>{
    let active=true
    const timer=setTimeout(()=>{
      void api.listDocuments(token,libraryId,{page:docPage,size:10,name:docName||undefined}).then(page=>{
        if(active){setDocs(page);setDocId(old=>page.records.some(d=>d.id===old)?old:(page.records[0]?.id||''));setError('')}
      }).catch(e=>{if(active)setError(message(e))})
    },200)
    return ()=>{active=false;clearTimeout(timer)}
  },[docPage,docName,token,libraryId,tick])
  return <section className="ws-editor">
    <aside className="ws-panel"><div className="ws-row ws-between"><h3>选择文档</h3>
      <button className="icon-button" title="刷新文档" onClick={()=>setTick(v=>v+1)}><RefreshCw size={15}/></button></div>
      <input type="search" aria-label="筛选文档" placeholder="搜索文档" value={docName} onChange={e=>{setDocName(e.target.value);setDocPage(1)}}/>
      {error&&<span className="ws-error">{error}</span>}
      {docs?.records.map(d=><button type="button" className="ws-doc" key={d.id} aria-pressed={docId===d.id} onClick={()=>setDocId(d.id)}>
        <span title={d.fileName}>{d.fileName}</span><small>{d.chunkCount??0} 片</small></button>)}
      {docs&&docs.total>10&&<Pager page={docPage} setPage={setDocPage} total={docs.total} size={10}/>}
    </aside>
    {docId?<ChunkEditor key={docId} token={token} knowledgeBaseId={libraryId} documentId={docId} refresh={()=>{setTick(v=>v+1);onChanged()}}/>
      :<div className="ws-empty">请选择已建立索引的文档</div>}
  </section>
}

function ChunkEditor({token,knowledgeBaseId,documentId,refresh}:{
  token:string;knowledgeBaseId:string;documentId:string;refresh:()=>void
}){
  const [page,setPage]=useState(1)
  const [term,setTerm]=useState('')
  const [data,setData]=useState<Editor>()
  const can = useCan()
  const editable = can('chunk:edit')
  const [edit,setEdit]=useState<{action:Action;piece?:Piece;revision:string}>()
  const [source,setSource]=useState<Piece>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [notice,setNotice]=useState('')
  const [tick,setTick]=useState(0)
  useEffect(()=>{
    let active=true
    const timer=setTimeout(()=>{
      request<Editor>(managePath,{token,query:{knowledgeBaseId,documentId,page,size:8,term:term.trim()||undefined}})
        .then(res=>{if(active){
          if(!res.chunks.records.length&&page>1){setPage(page-1);return}
          setError('');setData(res)
        }}).catch(e=>{if(active)setError(message(e))})
    },160)
    return ()=>{active=false;clearTimeout(timer)}
  },[token,knowledgeBaseId,documentId,page,term,tick])
  const start=(action:Action,piece?:Piece)=>{if(data){setError('');setNotice('');setEdit({action,piece,revision:data.revision})}}
  async function submit(fields:FormData){
    if(!edit||busy)return
    setBusy(true);setError('')
    try{
      await request(managePath,{token,method:'POST',json:{knowledgeBaseId,documentId,revision:edit.revision,
        action:edit.action,chunkId:edit.piece?.id,content:fields.get('content'),headingPath:fields.get('heading')}})
      setNotice(edit.action==='RESET'?'已提交自动切分，请在任务中心查看进度':actions[edit.action]+'成功')
      if(edit.action==='ADD'){setTerm('');setPage(Math.ceil(((data?.chunks.total??0)+1)/8))}
      setData(undefined)
      setEdit(undefined);setTick(n=>n+1);refresh()
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <div className="ws-panel">
    <div className="ws-row ws-between"><h3>文档切片 · {data?.chunks.total??'…'}</h3>
      <div className="ws-row"><input type="search" aria-label="搜索切片正文" value={term} placeholder="搜索切片正文" onChange={e=>{setTerm(e.target.value);setPage(1)}}/>
        <button className="button secondary" onClick={()=>{refresh();setTick(n=>n+1)}}>刷新</button>
        {editable && <button className="button primary" disabled={!data?.chunks.total} onClick={()=>start('ADD')}><Plus size={16}/>新增切片</button>}</div></div>
    {data?.curated&&<div className="ws-job ws-row"><Blocks size={16}/>人工维护中，重建索引保留当前切片
      {editable && <button className="text-button" onClick={()=>start('RESET')}>恢复自动切分</button>}</div>}
    {notice&&<div role="status" className="ws-note">{notice}</div>}
    {error&&!edit&&<p role="alert" className="ws-error">{error}</p>}
    {!data&&!error&&<p className="ws-empty">正在读取切片…</p>}
    {data?.chunks.records.map(p=><article className="ws-piece" key={p.id}>
      <div className="ws-row ws-between"><strong>#{p.chunkIndex+1} {formatDocumentSource(p)}</strong>
        <span className={'status-pill '+(p.disabled?'status-pending':'status-ready')}>{p.disabled?'已禁用':'可检索'}</span></div>
      <p>{p.content}</p>
      <div className="ws-row">
        {can('document:download') && <button className="text-button" onClick={()=>setSource(p)}>查看原文</button>}
        {editable && (['EDIT','MERGE','EMBED',p.disabled?'ENABLE':'DISABLE','DELETE'] as Action[]).map(a=>
          <button key={a} className={'text-button '+(a==='DELETE'?'ws-error':'')} onClick={()=>start(a,p)}>{actions[a]}</button>)}
      </div></article>)}
    {data&&!data.chunks.records.length&&<p className="ws-empty">没有可显示的切片</p>}
    {data&&<Pager page={page} total={data.chunks.total} size={8} setPage={setPage}/>}
    {source&&<DocumentPreview token={token} knowledgeBaseId={knowledgeBaseId} documentId={documentId} {...source} highlight={term||source.content.slice(0,32)} onClose={()=>setSource(undefined)}/>}
    {editable && edit && <Modal title={actions[edit.action]} wide onClose={()=>{if(!busy)setEdit(undefined)}}>
      <h2>{actions[edit.action]} {edit.piece?'#'+(edit.piece.chunkIndex+1):''}</h2>
      <form className="modal-form" onSubmit={e=>{e.preventDefault();void submit(new FormData(e.currentTarget))}}>
        {['ADD','EDIT'].includes(edit.action)?<>
          <label>标题路径<input name="heading" maxLength={1024} defaultValue={edit.piece?.headingPath??''}/></label>
          <label>切片正文<textarea name="content" rows={9} maxLength={32000} required defaultValue={edit.piece?.content}/></label>
          <small>保存时同步生成向量，后续重建会保留人工内容。</small>
        </>:<p className="modal-lead">{edit.action==='RESET'?'将放弃所有人工修改，按原文件重新切分和索引。':
          edit.action==='MERGE'?'将当前切片与原文顺序中的下一片合并，重新生成向量。':
          edit.action==='DELETE'?'该切片将从索引中删除。原文件不受影响。':'确认执行「'+actions[edit.action]+'」操作？'}</p>}
        {error&&<div className="ws-error" role="alert">{error}</div>}
        <div className="modal-actions"><button type="button" className="button secondary" disabled={busy} onClick={()=>setEdit(undefined)}>取消</button>
          <button className="button primary" disabled={busy}>{busy?'处理中…':'确认'}</button></div>
      </form></Modal>}
  </div>
}
