import { useEffect, useState, useSyncExternalStore } from 'react'
import { ArrowDownToLine, FileUp, FolderSync, RefreshCw, Trash2 } from 'lucide-react'
import { api, request, type KnowledgeBaseSummary, type KnowledgeDocumentResponse, type PageResult } from '../api'
import { useCan } from '../access'
import { FilePicker } from './FilePicker'
import { FileUploadPicker, useFileUploadQueue } from './FileUploadQueue'
import { readUploads, subscribeUploads } from './uploadActivity'
import { RebuildDialog } from './LibraryTools'
import { ImportLibrary } from './VersionPanel'
import { message, Pager } from './WorkspaceReports'
import './BatchOperations.css'

const operations = {
  upload: {label:'上传文档', icon:FileUp},
  download: {label:'打包下载', icon:ArrowDownToLine},
  reindex: {label:'重建索引', icon:RefreshCw},
  remove: {label:'删除文档', icon:Trash2},
  migrate: {label:'迁移知识库', icon:FolderSync},
}
type Operation=keyof typeof operations
type Props={token:string;onChanged:()=>void}

export function BatchOperations({token,onChanged}:Props) {
  const can=useCan()
  const [action,setAction]=useState<Operation>()
  const [pending,setPending]=useState(false)
  const [library,setLibrary]=useState<KnowledgeBaseSummary>()
  const [notice,setNotice]=useState('')
  const uploads=useSyncExternalStore(subscribeUploads,readUploads)
  const rebuild=can('kb:list') && can('kb:rebuild')
  const available: Record<Operation,boolean>={
    upload:can('document:upload'), download:can('document:read') && can('document:download'),
    reindex:can('document:read') && rebuild, remove:can('document:read') && can('document:delete'),
    migrate:rebuild || ['kb:transfer','kb:create','kb:strategy','document:upload','chunk:edit'].every(k=>can(k)),
  }
  const choices=(Object.keys(operations) as Operation[]).filter(key=>available[key])
  if(!choices.length) return null
  const needsSelector=can('kb:list') && (action==='upload'||action==='reindex'||action==='remove'||(action==='migrate'&&rebuild))
  return <section className="ws-panel batch-center" aria-label="批量操作">
    <div className="ws-row"><strong>批量操作</strong>
      {choices.map(key=>{
        const {label,icon:Icon}=operations[key]
        return <button className={'button '+(action===key?'primary':'secondary')} key={key}
          aria-pressed={action===key} disabled={pending} onClick={()=>{
            setAction(action===key?undefined:key);setLibrary(undefined);setNotice('')
          }}><Icon size={15}/>{label}</button>
      })}
    </div>
    {action && available[action] && <div className="batch-body" key={action}>
      {needsSelector && <LibraryPicker token={token} selected={library} pending={pending}
        optional={action==='upload'||action==='remove'} onSelect={value=>{setLibrary(value);setNotice('')}}/>}
      {action==='migrate'&&<div className="ws-row">
        {rebuild&&<button className="button secondary" disabled={!library} onClick={()=>setPending(true)}>更换模型并重建</button>}
        <ImportLibrary token={token}/>
        {library&&pending&&<RebuildDialog library={library} token={token} close={()=>setPending(false)}
          submitted={()=>{setPending(false);setNotice('已提交整库重建，可在下方任务列表查看进度。');onChanged()}}/>}
      </div>}
      {(action!=='reindex'||library)&&action!=='migrate'&&<BatchForm key={library?.id} action={action} token={token} library={library}
        pending={pending} setPending={setPending} report={setNotice} onChanged={onChanged}/>}
    </div>}
    {notice&&<p role="status">{notice}</p>}
    {uploads.length>0&&<details><summary>本次会话最近上传 · {uploads.length} 份</summary>
      {uploads.map(row=><div key={row.id} className="batch-line"><span>{row.name}</span>
        <small>{row.state} · {row.completed}/{row.total}</small></div>)}</details>}
  </section>
}

function LibraryPicker({token,selected,pending,optional,onSelect}:{
  token:string;selected?:KnowledgeBaseSummary;pending:boolean;optional:boolean;onSelect:(item?:KnowledgeBaseSummary)=>void
}){
  const [query,setQuery]=useState({page:1,size:20,name:''})
  const [result,setResult]=useState<PageResult<KnowledgeBaseSummary>>()
  const [error,setError]=useState('')
  useEffect(()=>{
    let live=true
    setResult(undefined);setError('')
    api.listKnowledgeBases(token,query).then(r=>{if(live)setResult(r)}).catch(e=>{if(live)setError(message(e))})
    return ()=>{live=false}
  },[token,query])
  return <div className="flow">
    <form className="ws-row" onSubmit={e=>{
      e.preventDefault();setQuery({...query,page:1,name:String(new FormData(e.currentTarget).get('name')).trim()})
    }}>
      <select aria-label="批量操作目标" disabled={pending} value={selected?.id??''}
        onChange={e=>onSelect(result?.records.find(item=>item.id===e.target.value))}>
        <option value="">{optional?'所有文档（原件）':'请选择知识库'}</option>
        {selected&&!result?.records.some(it=>it.id===selected.id)&&<option value={selected.id}>{selected.name}</option>}
        {result?.records.map(item=><option key={item.id} value={item.id}>{item.name}</option>)}
      </select>
      <input type="search" aria-label="查找目标知识库" placeholder="按名称查找知识库" name="name" disabled={pending}/>
      <button className="button secondary" disabled={pending}>查找</button>
      {result?.total===0&&<small>无匹配知识库</small>}
    </form>
    {result&&result.total>query.size&&<Pager page={query.page} total={result.total} size={query.size} setPage={page=>setQuery({...query,page})}/>}
    {error&&<p role="alert" className="ws-error">{error}</p>}
  </div>
}

function BatchForm({token,action,library,pending,setPending,report,onChanged}:Props&{
  action:Operation;library?:KnowledgeBaseSummary;pending:boolean;setPending:(value:boolean)=>void;report:(s:string)=>void
}){
  const can=useCan()
  const queue=useFileUploadQueue()
  const [ids,setIds]=useState<string[]>([])
  const [refresh,setRefresh]=useState(0)
  const [error,setError]=useState('')
  const knowledgeBaseId=library?.id
  const recycle=can('kb:trash')
  const documents=knowledgeBaseId&&(action==='remove'||action==='reindex')
  const removal=documents?'移除引用':recycle?'移入回收站':'永久删除'
  async function execute(){
    if(pending) return
    if(action==='remove'&&!confirm(documents?
      '确认从「'+library?.name+'」移除 '+ids.length+' 份引用？保留账号原件。':
      '确认将 '+ids.length+' 份原件及其历史版本'+removal+'？有引用时将整批取消。'))return
    setPending(true);setError('');report('')
    try{
      if(action==='upload'){
        const batch=await queue.upload<unknown>(file=>knowledgeBaseId?
          api.uploadDocument(token,knowledgeBaseId,file):api.uploadFile(token,file))
        if(batch&&!batch.remaining)report('成功上传 '+batch.uploaded.length+' 份'+(knowledgeBaseId?'，可在下方查看索引任务。':'原件。'))
      }else if(action==='download'){
        const archive=await request<Blob>('/processing/archive/download',{token,method:'POST',binary:true,json:{fileIds:ids}})
        const a=document.createElement('a')
        a.href=URL.createObjectURL(archive);a.download='jarvis-files.zip';a.click()
        window.setTimeout(()=>URL.revokeObjectURL(a.href),30000)
        report('已打包 '+ids.length+' 份原件，下载已交给浏览器。')
      }else if(action==='reindex'){
        await request('/knowledge-bases/documents/batch',{token,method:'POST',json:{action:'REINDEX',knowledgeBaseId,ids}})
        report('已提交 '+ids.length+' 份重建任务，可在下方查看进度。')
      }else{
        if(recycle)await request('/workspace/trash',{token,method:'POST',json:{kind:documents?'DOCUMENT':'FILE',knowledgeBaseId,ids}})
        else if(documents)await request('/knowledge-bases/documents/batch',{token,method:'POST',json:{action:'UNLINK',knowledgeBaseId,ids}})
        else await request('/files/batch',{token,method:'DELETE',query:{fileIds:ids.join(',')}})
        report('已处理 '+ids.length+' 份'+(documents?'引用，原件已保留。':'原件。'))
      }
      setIds([]);setRefresh(n=>n+1)
      if(action!=='download')onChanged()
    }catch(e){setError(message(e))}finally{setPending(false)}
  }
  return <>
    {action==='upload'?<FileUploadPicker queue={queue}/>:documents?
      <DocumentPicker token={token} knowledgeBaseId={knowledgeBaseId} reindex={action==='reindex'} refresh={refresh}
        ids={ids} setIds={setIds} pending={pending}/>:
      <FilePicker token={token} selectedIds={ids} onChange={setIds} disabled={pending} refreshKey={refresh}/>}
    {error&&<p className="ws-error" role="alert">{error}</p>}
    <div className="ws-row">
      <button className={'button '+(action==='remove'?'secondary ws-error':'primary')} onClick={()=>void execute()}
        disabled={pending||(action==='upload'?!queue.uploadable:!ids.length||ids.length>100)}>
        {pending?'处理中…':action==='upload'?'开始上传':action==='download'?'下载 ZIP':action==='reindex'?'提交重建':removal}
      </button>
      {action==='download'&&<small>最多 100 份原件，合计不超过 100 MiB。</small>}
      {action==='remove'&&<small>{documents?'仅从所选知识库移除引用，保留原件。':'若要保留原件并移除引用，请先选择知识库。有引用的原件无法删除。'}</small>}
      {action==='upload'&&<small>{library?'上传到「'+library.name+'」并提交索引。':'仅上传原件，不自动引用。'}上传中请勿离开本页。</small>}
      {ids.length>100&&<span className="ws-error">一次最多处理 100 份</span>}
      {pending&&action!=='upload'&&<progress aria-label="批量处理进度"/>}
    </div>
  </>
}

function DocumentPicker({token,knowledgeBaseId,refresh,reindex,ids,setIds,pending}:{
  token:string;knowledgeBaseId:string;refresh:number;reindex:boolean;ids:string[];setIds:(values:string[])=>void;pending:boolean
}){
  const [result,setResult]=useState<PageResult<KnowledgeDocumentResponse>>()
  const [query,setQuery]=useState({page:1,size:8,name:''})
  const [error,setError]=useState('')
  useEffect(()=>{
    let live=true
    setResult(undefined);setError('')
    api.listDocuments(token,knowledgeBaseId,query).then(r=>{
      if(!live)return
      if(!r.records.length&&query.page>1)setQuery({...query,page:query.page-1})
      else setResult(r)
    }).catch(e=>{if(live)setError(message(e))})
    return ()=>{live=false}
  },[token,knowledgeBaseId,refresh,query])
  const eligible=(row:KnowledgeDocumentResponse)=>!reindex||
    (['READY','FAILED'].includes(row.status)&&(!row.reviewState||['PUBLISHED','APPROVED'].includes(row.reviewState)))
  const pageIds=result?.records.filter(eligible).map(d=>d.id)??[]
  const selected=pageIds.length>0&&pageIds.every(id=>ids.includes(id))
  return <div className="flow">
    <form className="ws-row" onSubmit={e=>{
      e.preventDefault();setQuery({...query,page:1,name:String(new FormData(e.currentTarget).get('name')).trim()});setIds([])
    }}>
      <input name="name" type="search" aria-label="批量查找文档" placeholder="按文档名称筛选" disabled={pending}/>
      <button className="button secondary" disabled={pending}>筛选</button>
      <label><input type="checkbox" checked={selected} disabled={pending||!pageIds.length}
        onChange={e=>setIds(e.target.checked?[...new Set([...ids,...pageIds])]:ids.filter(id=>!pageIds.includes(id)))}/> 本页可选项</label>
      <small>已选 {ids.length} 份</small>
      {!!ids.length&&<button type="button" className="text-button" disabled={pending} onClick={()=>setIds([])}>清空选择</button>}
    </form>
    {error&&<p role="alert" className="ws-error">{error}</p>}
    {result?.records.map(row=><label key={row.id} className="batch-line">
      <span><input type="checkbox" disabled={pending||!eligible(row)} checked={ids.includes(row.id)}
        onChange={e=>setIds(e.target.checked?[...ids,row.id]:ids.filter(id=>id!==row.id))}/> {row.fileName}</span>
      <small>{{FAILED:'失败',PENDING:'等待处理',PROCESSING:'处理中',READY:'已就绪'}[row.status]}</small>
    </label>)}
    {result?.total===0&&<p className="ws-empty">无匹配文档</p>}
    {result&&result.total>query.size&&<Pager total={result.total} size={query.size} page={query.page} setPage={page=>setQuery({...query,page})}/>}
  </div>
}
