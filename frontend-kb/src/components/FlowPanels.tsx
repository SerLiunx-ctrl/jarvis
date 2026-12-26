import { lazy, useEffect, useState } from 'react'
import { Bell, Check, RefreshCw, Plus, X } from 'lucide-react'
import { request, type PageResult } from '../api'
import { useCan } from '../access'
import { Pager, message } from './WorkspaceReports'

const BatchOperations = lazy(() => import('./BatchOperations').then(m => ({default: m.BatchOperations})))

const path = '/workflows/'
const states:Record<string,string> = {PENDING:'排队中',PROCESSING:'执行中',PAUSED:'已暂停',READY:'已完成',FAILED:'失败',CANCELLED:'已取消'}
const kinds:Record<string,string> = {DOCUMENT:'文档索引',REBUILD:'整库重建'}
const stages:Record<string,string> = {QUEUED:'等待领取',PARSING:'解析原文',CHUNKING:'切片',EMBEDDING:'向量化',PUBLISHING:'发布中',COMPLETED:'完成'}
const actions:Record<string,string> = {PAUSE:'暂停',RESUME:'继续',RETRY:'重试',CANCEL:'取消'}
type Task={id:string;knowledgeBaseId:string;library:string;kind:string;name:string;state:string;stage:string;processed:number;total:number;error:string;updatedAt:string;priority:number}
type Notice={id:string;category:string;message:string;at:string;seen:boolean}
const date=(value:string)=>new Date(value).toLocaleString('zh-CN',{hour12:false})
export function NoticeBell({token,view,onClick}:{token:string;view:string;onClick:()=>void}){
  const [count,setCount]=useState(0)
  useEffect(()=>{
    let active=true
    const check=()=>{if(!document.hidden)void request<PageResult<Notice>>(path+'notices',{token,query:{unread:true,size:1}})
      .then(p=>{if(active)setCount(p.total)}).catch(()=>{})}
    check()
    const timer=window.setInterval(check,30000)
    window.addEventListener('notice-read',check)
    return ()=>{active=false;clearInterval(timer);window.removeEventListener('notice-read',check)}
  },[token,view])
  return <button className="icon-button flow-bell" onClick={onClick} aria-label={`通知中心，${count} 条未读`} title={`${count} 条未读通知`}><Bell size={17}/>{count>0&&<i/>}</button>
}

export function FlowList({token,view}:{token:string;view:'notices'|'tasks'}){
  const tasks=view==='tasks'
  const can=useCan()
  const [page,setPage]=useState(1)
  const [refresh,setRefresh]=useState(0)
  const [pending,setPending]=useState(false)
  const [error,setError]=useState('')
  const [filter,setFilter]=useState({kind:'',state:'',name:'',unread:false})
  const [items,setItems]=useState<PageResult<Task|Notice>>()
  useEffect(()=>{
    let live=true
    let timer:number
    const update=async()=>{
      try {
        const {kind,state,name,unread}=filter
        const result=await request<PageResult<Task|Notice>>(path+view,{token,query:{page,size:20,kind:kind||undefined,state:state||undefined,name:name||undefined,unread:unread||undefined}})
        if(live){setItems(result);setError('');if(page>1&&!result.records.length)setPage(page-1)}
      }catch(e){if(live)setError(message(e))}
      if(live)timer=window.setTimeout(update,30000)
    }
    void update()
    return ()=>{live=false;clearTimeout(timer)}
  },[page,filter,view,token,refresh])
  async function change(id?:string,kind?:string,action?:string){
    if(action==='CANCEL'&&!confirm('取消任务？已成功发布的索引会保留。'))return
    setPending(true)
    try {
      await request(path+view,{token,method:'POST',json:{id,kind,action}})
      setRefresh(n=>n+1)
      if(!tasks)window.dispatchEvent(new Event('notice-read'))
    }catch(e){setError(message(e))}finally{setPending(false)}
  }
  return <div className="view-enter">
    <div className="page-heading"><div><h1>{tasks?'任务中心':'通知中心'}</h1><p>共 {items?.total??'—'} 条 · 每 30 秒刷新</p></div>
      <div className="page-actions">{!tasks&&<button className="button secondary" disabled={pending} onClick={()=>void change()}><Check size={15}/>全部标为已读</button>}
      <button className="button secondary" onClick={()=>setRefresh(n=>n+1)}><RefreshCw size={15}/>刷新</button></div></div>
    {tasks&&<BatchOperations token={token} onChanged={()=>setRefresh(n=>n+1)}/>}
    <section className="ws-panel flow">
      {tasks?<form className="ws-row" onSubmit={e=>{e.preventDefault();setFilter({...filter,name:String(new FormData(e.currentTarget).get('name')).trim()});setPage(1)}}>
        <input name="name" type="search" aria-label="任务名称" placeholder="搜索任务或文档名称"/>
        <select aria-label="任务类型" value={filter.kind} onChange={e=>{setFilter({...filter,kind:e.target.value});setPage(1)}}><option value="">全部类型</option>{Object.entries(kinds).map(([k,v])=><option key={k} value={k}>{v}</option>)}</select>
        <select aria-label="任务状态" value={filter.state} onChange={e=>{setFilter({...filter,state:e.target.value});setPage(1)}}><option value="">全部状态</option>{Object.entries(states).map(([k,v])=><option key={k} value={k}>{v}</option>)}</select>
        <button className="button secondary">搜索</button></form>:<label className="ws-row"><input type="checkbox" checked={filter.unread} onChange={e=>{setFilter({...filter,unread:e.target.checked});setPage(1)}}/>仅显示未读</label>}
      {error&&<p role="alert" className="ws-error">{error}</p>}
      {items?.records.map(t=>'category'in t?<article className="flow-entry" key={t.id}>
        <div><strong>{t.category}</strong><small>{date(t.at)}</small></div><span>{t.message}</span>
        {t.seen?<small>已读</small>:<button className="text-button" disabled={pending} onClick={()=>void change(t.id)}>标为已读</button>}
      </article>:<article className="flow-entry" key={t.kind+t.id}>
        <div><strong>{t.name}</strong><small>{kinds[t.kind]} {t.library&&' · '+t.library} · {date(t.updatedAt)}</small></div>
        <div>{states[t.state]||t.state}{t.state==='PROCESSING'&&stages[t.stage]?' · '+stages[t.stage]:''}
          {t.total>0&&<small><progress value={t.processed||0} max={t.total}/> {t.processed}/{t.total}</small>}
          {t.error&&t.state==='FAILED'&&<small className="ws-error">{t.error}</small>}</div>
        <div className="ws-row">
          {can('kb:list')&&<a className="text-button" href={'/workspace/libraries/detail?knowledgeBaseId='+t.knowledgeBaseId+(t.kind==='DOCUMENT'?'&documentId='+t.id:'')}>详情</a>}
          {can('kb:rebuild')&&t.state==='PENDING'&&<button className="text-button" disabled={pending} onClick={async()=>{
            const value=window.prompt('优先级 -5 至 5，越大越先领取。每级折算 5 分钟等待时长。',String(t.priority))
            if(value===null)return
            if(!/^-?[0-5]$/.test(value)){setError('优先级须为 -5 至 5 的整数');return}
            setPending(true)
            try{await request('/workspace/priority',{token,method:'PUT',json:{kind:t.kind,id:t.id,priority:+value}});setRefresh(n=>n+1);setError('')}
            catch(e){setError(message(e))}finally{setPending(false)}
          }}>优先级 {t.priority}</button>}
          {can('kb:rebuild')&&(t.state==='PAUSED'?['RESUME','CANCEL']:['PENDING','PROCESSING'].includes(t.state)?['PAUSE','CANCEL']:['FAILED','CANCELLED'].includes(t.state)?['RETRY']:[])
            .map(a=><button className="text-button" disabled={pending} key={a} onClick={()=>void change(t.id,t.kind,a)}>{actions[a]}</button>)}
        </div>
      </article>)}
      {!items?.records.length&&!error&&<p className="ws-empty">{!items?'正在读取…':tasks?'暂无符合条件的任务':'暂无通知'}</p>}
      {items&&<Pager page={page} total={items.total} size={20} setPage={setPage}/>}
    </section>
  </div>
}

type TextFile = {fileId:string;version:number;content:string}
type Editable = {token:string;fileId:string;format:string;onSaved:(version:number)=>void}
export function OnlineText(props:Editable){
  const can=useCan()
  const [active,setActive]=useState(false)
  if(!['TXT','MARKDOWN'].includes(props.format)||!['document:download','document:update','document:upload'].every(k=>can(k)))return null
  return <section className="flow flow-box">
    {!active?<button className="text-button" onClick={()=>setActive(true)}>在线编辑原文</button>:<TextEditor {...props} close={()=>setActive(false)}/>}
  </section>
}
function TextEditor({token,fileId,onSaved,close}:Editable & {close:()=>void}){
  const [file,setFile]=useState<TextFile>()
  const [draft,setDraft]=useState('')
  const [saving,setSaving]=useState(false)
  const [error,setError]=useState('')
  const [auto,setAuto]=useState<boolean>(true)
  const dirty=!!file&&file.content!==draft
  useEffect(()=>{
    let active=true
    void request<TextFile>(path+'text',{token,query:{fileId}}).then(r=>{if(active){setFile(r);setDraft(r.content)}}).catch(e=>{if(active)setError(message(e))})
    return ()=>{active=false}
  },[fileId,token])
  async function save(){
    if(!file||!dirty||saving)return
    setSaving(true);setError('')
    try{
      const next=await request<TextFile>(path+'text',{token,method:'PUT',json:{...file,content:draft}})
      setFile(next);onSaved(next.version)
    }catch(e){setError(message(e));setAuto(false)}finally{setSaving(false)}
  }
  useEffect(()=>{
    if(!dirty||!auto||saving||error)return
    const timer=setTimeout(()=>void save(),5000)
    return ()=>clearTimeout(timer)
  },[file,draft,dirty,auto,saving,error])
  useEffect(()=>{
    if(!dirty)return
    const guard=(e:BeforeUnloadEvent)=>{e.preventDefault();e.returnValue=true}
    window.addEventListener('beforeunload',guard)
    return ()=>window.removeEventListener('beforeunload',guard)
  },[dirty])
  return <>
    <div className="ws-row ws-between"><strong>在线编辑 {file&&'v'+file.version}</strong>
      <button type="button" className="text-button" disabled={saving} onClick={()=>{if(!dirty||confirm('放弃尚未保存的内容？'))close()}}>关闭编辑</button></div>
    {file&&<><p className="ws-note">保存会生成历史版本，并重新索引所有知识库中的引用。停止输入 5 秒后自动保存。</p>
      <textarea aria-label="原文内容" rows={14} value={draft} onChange={e=>setDraft(e.target.value)}/>
      <div className="ws-row ws-between">
        <label><input type="checkbox" checked={auto} onChange={e=>setAuto(e.target.checked)}/> 自动保存</label>
        <small role="status">{saving?'保存中…':dirty?'有待保存的改动':'原文已同步'}</small>
        <button type="button" className="button primary" disabled={saving||!dirty} onClick={()=>void save()}>立即保存</button>
      </div></>}
    {error&&<p className="ws-error" role="alert">{error} {file&&'请先保留草稿，关闭后重新打开可查看最新版本。'}</p>}
  </>
}

export function Properties({items,onChange}:{items:string[][];onChange:(items:string[][])=>void}){
  return <div className="flow flow-props">
    {items.map(([key,value],i)=><div key={i} className="ws-row">
      <input placeholder="属性名称，如部门" aria-label="属性名称" value={key} onChange={e=>onChange(items.map((a,j)=>i===j?[e.target.value,value]:a))}/>
      <input placeholder="属性值，如研发部" aria-label="属性值" value={value} onChange={e=>onChange(items.map((a,j)=>i===j?[key,e.target.value]:a))}/>
      <button type="button" className="icon-button" aria-label="移除属性" onClick={()=>onChange(items.filter((_,j)=>i!==j))}><X size={15}/></button>
    </div>)}
    <button type="button" className="text-button" onClick={()=>onChange([...items,['','']])}><Plus size={15}/>添加属性</button>
  </div>
}
type Meta={validFrom:string|null;validUntil:string|null;revision:string;metadata:Record<string,string>}
function localDate(s:string|null){
  if(!s)return ''
  const date=new Date(s)
  return new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,19)
}
export function MetadataEditor({token,knowledgeBaseId,documentId}:{token:string;knowledgeBaseId:string;documentId:string}){
  const [data,setData]=useState<Meta>()
  const [items,setItems]=useState<string[][]>([])
  const [issue,setIssue]=useState('')
  const [saved,setSaved]=useState(false)
  const [busy,setBusy]=useState(false)
  const can=useCan()
  useEffect(()=>{
    let live=true
    void request<Meta>(path+'metadata',{token,query:{knowledgeBaseId,documentId}}).then(d=>{if(live){setData(d);setItems(Object.entries(d.metadata||{}))}}).catch(e=>{if(live)setIssue(message(e))})
    return ()=>{live=false}
  },[token,knowledgeBaseId,documentId])
  async function save(form:FormData){
    const fields=items.map(row=>row.map(t=>t.trim()))
    if(fields.some(row=>!row[0]||!row[1])||new Set(fields.map(row=>row[0])).size!==fields.length){setIssue('请填写完整的属性名称和值，名称不能重复');return}
    const date=(name:string)=>form.get(name)?new Date(String(form.get(name))).toISOString():null
    setBusy(true);setIssue('');setSaved(false)
    try{
      const d=await request<Meta>(path+'metadata',{token,method:'PUT',json:{knowledgeBaseId,documentId,revision:data?.revision,validFrom:date('start'),validUntil:date('end'),metadata:Object.fromEntries(fields)}})
      setData(d);setItems(Object.entries(d.metadata||{}));setSaved(true)
    }catch(e){setIssue(message(e))}finally{setBusy(false)}
  }
  const state=data?.validUntil&&Date.parse(data.validUntil)<=Date.now()?'已过期':data?.validFrom&&Date.parse(data.validFrom)>Date.now()?'尚未生效':data?.validUntil?'有效至 '+date(data.validUntil):'长期有效'
  return <details className="flow flow-box"><summary>文档属性与有效期 · {data?state:issue?'读取失败':'读取中'}</summary>
    {data&&<form onChange={()=>setSaved(false)} onSubmit={e=>{e.preventDefault();void save(new FormData(e.currentTarget))}}>
      <fieldset disabled={!can('document:update')||busy}><div className="ws-row">
        <label>生效时间 <input type="datetime-local" name="start" step="1" defaultValue={localDate(data.validFrom)}/></label>
        <label>失效时间 <input type="datetime-local" name="end" step="1" defaultValue={localDate(data.validUntil)}/></label>
        <small>按本地时间填写，留空不限。有效期外不参与检索。</small>
      </div><Properties items={items} onChange={setItems}/>
      {can('document:update')&&<button className="button primary">保存属性</button>}</fieldset>
      {saved&&<small role="status">文档属性已更新</small>}
    </form>}
    {issue&&<p className="ws-error" role="alert">{issue}</p>}
  </details>
}
