import { useEffect, useState, useSyncExternalStore } from 'react'
import { ChartNoAxesCombined, ListChecks, RefreshCw, ChevronLeft, ChevronRight } from 'lucide-react'
import { api, request, type DocumentStatus, type PageResult } from '../api'
import { Modal } from './Dialogs'
import { subscribeUploads, readUploads } from './uploadActivity'
import './WorkspaceTools.css'

export interface Task {
  id: string; knowledgeBaseId: string; library: string; fileName: string; format: string; createdAt: string
  status: DocumentStatus; stage: string | null; processed: number; total: number | null; error: string | null
}
export interface Overview {
  libraries: number; files: number; bytes: number; documents: number; published: number; active: number; failed: number
  chunks: number; recent: Task[]
}
export interface Job {
  id: string; knowledgeBaseId: string; knowledgeBaseName: string; model: string; dimensions: number; processed: number; total: number
  status: DocumentStatus; error: string | null; createdAt: string
}
type Measure = {label: string; value: number}
type Charts = Record<'storage'|'popular'|'formats'|'misses'|'applications'|'errors', Measure[]> &
  { growth: { day: string; files: number; chunks: number }[] }
const phases: Record<string,string> = { PENDING: '排队中', PROCESSING: '构建中', PARSING: '解析中', CHUNKING: '切片中', EMBEDDING: '向量化',
  PUBLISHING: '发布中', QUEUED: '排队中', COMPLETED: '已完成', READY: '已完成', FAILED: '失败' }
export function message(e: unknown) { return e instanceof Error ? e.message : '操作失败，请稍后重试' }
export function space(bytes: number) {
  return bytes >= 1048576 ? (bytes/1048576).toFixed(1) + ' MB' : bytes >= 1024 ? (bytes/1024).toFixed(1) + ' KB' : bytes + ' B'
}

export function Pager({ page, total, size, setPage }: { page:number; total:number; size:number; setPage:(p:number)=>void }) {
  const max = Math.max(1, Math.ceil(total/size))
  return <div className="ws-row ws-pager"><span>共 {total} 条</span>
    <button className="icon-button" type="button" title="上一页" disabled={page<=1} onClick={()=>setPage(page-1)}><ChevronLeft size={16}/></button>
    <span>{page} / {max}</span>
    <button className="icon-button" type="button" title="下一页" disabled={page>=max} onClick={()=>setPage(page+1)}><ChevronRight size={16}/></button>
  </div>
}

export function TaskCenter({token, onOpen}: { token:string; onOpen:(kb:string,id?:string)=>void }) {
  const [open,setOpen]=useState(false)
  const [mode,setMode]=useState<'docs'|'jobs'|'uploads'>('docs')
  const [status,setStatus]=useState('')
  const [page,setPage]=useState(1)
  const [tick,setTick]=useState(0)
  const [docs,setDocs]=useState<PageResult<Task>>()
  const [jobs,setJobs]=useState<PageResult<Job>>()
  const [error,setError]=useState('')
  const uploads=useSyncExternalStore(subscribeUploads,readUploads)
  const fresh=()=>setTick(t=>t+1)
  useEffect(()=>{
    if (!open || mode==='uploads') return
    let active=true
    const load=async()=>{
      try {
        if(mode==='docs'){
          const data=await request<PageResult<Task>>('/workspace/tasks',{token,query:{page,size:8,status:status||undefined}})
          if(active)setDocs(data)
        }else{
          const data=await request<PageResult<Job>>('/knowledge-bases/rebuild',{token,query:{page,size:8}})
          if(active)setJobs(data)
        }
        if(active)setError('')
      }catch(e){ if(active)setError(message(e)) }
    }
    void load()
    const timer=setInterval(()=>{if(!document.hidden)void load()},30000)
    return ()=>{active=false;clearInterval(timer)}
  },[mode,open,token,status,page,tick])
  async function retry(doc:Task) {
    try {await api.reindexDocument(token,doc.knowledgeBaseId,doc.id);setPage(1);fresh()} catch(e){setError(message(e))}
  }
  const data=mode==='docs'?docs:jobs
  return <>
    <button className="icon-button ws-tasks" aria-label="任务中心" title="任务中心" onClick={()=>setOpen(true)}>
      <ListChecks size={19}/>{uploads.some(u=>u.state==='上传中')&&<i/>}
    </button>
    {open&&<Modal title="任务中心" wide onClose={()=>setOpen(false)}>
      <h2>任务中心</h2>
      <div className="ws-tabs">{(['docs','jobs','uploads'] as const).map((id,i)=>
        <button key={id} type="button" aria-pressed={mode===id} onClick={()=>{setMode(id);setPage(1);setError('')}}>
          {['文档索引','整库重建','本次上传'][i]}</button>)}</div>
      {mode!=='uploads'&&<div className="ws-row ws-between"><small>每 30 秒更新一次</small>
        {mode==='docs'&&<select aria-label="任务状态" value={status} onChange={e=>{setStatus(e.target.value);setPage(1)}}>
          <option value="">全部状态</option>{['PROCESSING','PENDING','FAILED','READY'].map(v=><option key={v} value={v}>{phases[v]}</option>)}</select>}
        <button className="icon-button" title="刷新任务" onClick={fresh}><RefreshCw size={15}/></button></div>}
      {error&&<p role="alert" className="ws-error">{error}</p>}
      {mode==='uploads'?<>{uploads.map(u=><div key={u.id} className="ws-task"><span>{u.name}</span><span>{u.state} · {u.completed}/{u.total}</span></div>)}
        {!uploads.length&&<p className="ws-empty">本次会话暂无上传记录</p>}</>:<>
        {mode==='docs'?docs?.records.map(t=><div className="ws-task" key={t.id}>
          <div><button type="button" className="text-button" onClick={()=>{setOpen(false);onOpen(t.knowledgeBaseId,t.id)}}>{t.fileName}</button>
            <small>{t.library} · {new Date(t.createdAt).toLocaleString('zh-CN')}</small>
            {t.error&&<small className="ws-error">{t.error}</small>}</div>
          <div>{phases[t.stage||t.status]}{t.total!=null&&` · ${t.processed}/${t.total}`}
            {t.status==='PROCESSING'&&<progress max={t.total||1} value={t.total?t.processed:undefined}/>}
            {t.status==='FAILED'&&<button className="text-button" onClick={()=>void retry(t)}>重试</button>}</div></div>)
          :jobs?.records.map(j=><div className="ws-task" key={j.id}><div>
            <button type="button" className="text-button" onClick={()=>{setOpen(false);onOpen(j.knowledgeBaseId)}}>{j.knowledgeBaseName}</button>
            <small>{j.model} · {j.dimensions} 维 · {new Date(j.createdAt).toLocaleString('zh-CN')}</small>
            {j.error&&<small className="ws-error">{j.error}</small>}</div><div>{phases[j.status]} · {j.processed}/{j.total}
            <progress max={j.total} value={j.processed}/></div></div>)}
        {data&&!data.records.length&&<p className="ws-empty">没有符合条件的任务</p>}
        {data&&<Pager total={data.total} size={8} page={page} setPage={setPage}/>}
      </>}
    </Modal>}
  </>
}

function Ranking({title,rows,bytes=false}:{title:string;rows:Measure[];bytes?:boolean}) {
  const max=Math.max(1,...rows.map(r=>r.value))
  return <section className="ws-panel"><h3>{title}</h3>
    {rows.length===0?<p className="ws-empty">暂无数据</p>:rows.map((row,i)=>
      <div key={i} className="ws-rank"><div className="ws-row ws-between"><span title={row.label}>{row.label}</span>
        <strong>{bytes?space(row.value):row.value.toLocaleString()}</strong></div>
        <div><i style={{width:row.value/max*100+'%'}}/></div></div>)}
  </section>
}
export function WorkspaceCharts({token}:{token:string}) {
  const [days,setDays]=useState(7)
  const [result,setResult]=useState<{summary:Overview;charts:Charts}>()
  const [error,setError]=useState('')
  const [tick,setTick]=useState(0)
  useEffect(()=>{
    let active=true
    Promise.all([request<Overview>('/workspace/overview',{token}),request<Charts>('/workspace/charts',{token,query:{days}})])
      .then(([summary,charts])=>{if(active){setResult({summary,charts});setError('')}})
      .catch(e=>{if(active)setError(message(e))})
    return ()=>{active=false}
  },[days,tick,token])
  const {summary:o,charts:c}=result??{}
  const [series,setSeries]=useState<'files'|'chunks'>('files')
  const peak=Math.max(1,...(c?.growth??[]).map(d=>d[series]))
  return <section className="ws-charts">
    <div className="ws-row ws-between"><h2><ChartNoAxesCombined size={19}/> 资源与使用情况</h2>
      <div className="ws-row"><select aria-label="趋势与排名范围" value={days} onChange={e=>setDays(Number(e.target.value))}>
        <option value={7}>近 7 天</option><option value={30}>近 30 天</option></select>
        <button className="icon-button" title="刷新统计" onClick={()=>setTick(t=>t+1)}><RefreshCw size={16}/></button></div></div>
    {error&&<p role="alert" className="ws-error">{error}</p>}
    {o&&c&&<>
      <div className="ws-kpis">{[['当前原件容量',space(o.bytes)],['原文件',o.files],['已发布切片',o.chunks],
        ['当前索引失败率',o.documents?(100*o.failed/o.documents).toFixed(1)+'%':'—']].map(([k,v])=>
          <div key={k}><small>{k}</small><b>{v}</b></div>)}</div>
      <div className="ws-grids">
        <section className="ws-panel"><div className="ws-row ws-between"><h3>每日新增</h3>
          <select aria-label="每日新增指标" value={series} onChange={e=>setSeries(e.target.value as typeof series)}>
            <option value="files">原文件</option><option value="chunks">切片</option></select></div>
          <div className="ws-bars">{c.growth.map(d=><div key={d.day} title={d.day+' · '+d[series]} tabIndex={0}>
            <b>{d[series]}</b><i style={{height:d[series]/peak*75+'%'}}/></div>)}</div>
          <div className="ws-row ws-between"><small>{c.growth[0]?.day}</small><small>统计当前留存数据</small><small>{c.growth.at(-1)?.day}</small></div>
        </section>
        <Ranking title="文件格式分布" rows={c.formats}/>
        <Ranking title="各库引用容量 · 前 10" rows={c.storage} bytes/>
        <Ranking title="知识库检索量 · 前 10" rows={c.popular}/>
        <Ranking title="应用调用量 · 前 10" rows={c.applications}/>
        <Ranking title="未命中问题 · 按库次" rows={c.misses}/>
        <Ranking title="当前索引失败原因" rows={c.errors}/>
        <Ranking title="文档索引状态" rows={[
          { label: '已就绪', value: o.documents - o.active - o.failed },
          { label: '排队与处理中', value: o.active },
          { label: '失败', value: o.failed },
        ]}/>
      </div>
    </>}
  </section>
}
