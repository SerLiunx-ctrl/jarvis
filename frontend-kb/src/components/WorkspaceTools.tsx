import { Activity, useEffect, useState, useLayoutEffect, useRef, type ReactNode } from 'react'
import { Trash2, RotateCcw, X, ArrowUpRight, Search, PanelsTopLeft, SlidersHorizontal } from 'lucide-react'
import { message, usePage, useResource } from '../access'
import { request, type PageResult } from '../api'
import { Modal } from './Dialogs'
import { Pager } from './WorkspaceReports'
import { DocumentPreview } from './DocumentPreview'
import './WorkspaceToolsPlus.css'
import { StorageCheck } from './OperationsPanel'
import { useCan } from '../access'

type Pref={layout:string; retentionDays:number}
type RecordKind='LIBRARY'|'FILE'|'DOCUMENT'|'APPLICATION'|'CHUNK'
type Result={kind:RecordKind;id:string;library?:string;document?:string;label:string;excerpt?:string;indexedVersion?:number}
const labels={LIBRARY:'知识库',FILE:'原文件',DOCUMENT:'库内文档',APPLICATION:'应用',CHUNK:'切片'}
type Removed={kind:RecordKind;id:string;name:string;createdAt:string;expiresAt:string;bytes:number}
const path='/workspace/'
const prefs=path+'preferences'
function goto(r:Result){
  if(r.kind==='APPLICATION') return path+'applications?appId='+r.id
  return path+'libraries/detail?knowledgeBaseId='+r.library+(r.document?'&documentId='+r.document:'')
}
export function Finder({token,onClose,navigate}:{token:string;onClose:()=>void;navigate:(p:string)=>void}){
  const [q,setQ]=useState(''),[kind,setKind]=useState(''),[page,setPage]=useState(1)
  const [result,setResult]=useState<PageResult<Result>>(),[error,setError]=useState('')
  const canPreview=useCan()('document:download')
  const [preview,setPreview]=useState<Result>()
  useEffect(()=>{
    let current=true
    setResult(undefined);setError('')
    const timer=setTimeout(()=>{
      if(!q.trim())return
      request<PageResult<Result>>(path+'find',{token,query:{q:q.trim(),kind,page,size:8}}).then(list=>{
        if(current)setResult(list)
      }).catch(e=>{if(current)setError(message(e))})
    },200)
    return ()=>{current=false;clearTimeout(timer)}
  },[token,q,kind,page])
  return <Modal title="全局搜索" onClose={onClose} wide>
    <h2>全局搜索</h2>
    <div className="care-tools flow"><Search size={17}/><input type="search" autoFocus value={q} aria-label="全局搜索词" maxLength={150} placeholder="搜索名称或切片正文"
      onChange={e=>{setPage(1);setQ(e.target.value)}}/>
      <select aria-label="类型" value={kind} onChange={e=>{setPage(1);setKind(e.target.value)}}>
        <option value="">全部类型</option>{Object.entries(labels).map(([k,v])=><option value={k} key={k}>{v}</option>)}
      </select>
    </div>
    <div className="care-results">{result?.records.map(r=><button key={r.kind+r.id} disabled={!canPreview&&r.kind==='FILE'} title={!canPreview&&r.kind==='FILE'?'没有原件预览权限':undefined} onClick={()=>{
      if(canPreview&&(r.kind==='FILE'||r.kind==='CHUNK'))setPreview(r)
      else {navigate(goto(r));onClose()}
    }}><small>{labels[r.kind]}</small><span>{r.label}{r.excerpt&&<small>{r.excerpt}</small>}</span><ArrowUpRight size={15}/></button>)}
    {error?<p role="alert">{error}</p>:!result?.records.length&&<p className="ws-empty">{!q.trim()?'输入关键词搜索知识库、文档、切片和应用。':result?'未找到匹配项':'正在查找…'}</p>}</div>
    {result&&<Pager {...result} setPage={setPage}/>}
    {preview&&<DocumentPreview token={token} documentId={preview.document} knowledgeBaseId={preview.library}
      fileId={preview.kind==='FILE'?preview.id:undefined} version={preview.indexedVersion} highlight={q.trim()} onClose={()=>setPreview(undefined)}/>}
  </Modal>
}

export function TrashPanel({token,preferences}:{token:string;preferences:boolean}){
  const can=useCan()
  const bin=usePage<Removed>(token,path+'trash')
  const [q,setQ]=useState(''),[kind,setKind]=useState(''),[busy,setBusy]=useState(false)
  const [selected,setSelected]=useState<string[]>([]),[tip,setTip]=useState('')
  const rows=bin.data?.records||[]
  async function act(action:string,entryIds:string[]){
    if(!entryIds.length||busy)return
    if(action==='PURGE'&&!confirm('永久清除所选的 '+entryIds.length+' 项？此操作无法撤销。'))return
    setBusy(true);setTip('')
    try{
      await request(path+'trash/resolve',{token,method:'POST',json:{action,entryIds}})
      setSelected([]);bin.search({q,kind});setTip(action==='PURGE'?'已永久清除':'已恢复。恢复的知识库默认关闭应用访问。')
    }catch(e){setTip(message(e))}finally{setBusy(false)}
  }
  return <div className="view-enter"><div className="page-heading"><div><h1>回收站</h1><p>保留期内的原件和历史版本仍占用存储。恢复时请一并选择所需的上级库和原件。</p></div>
    {preferences&&<Preferences token={token} retention/>}</div>
    <section className="care flow">
      <form className="care-tools" onSubmit={e=>{e.preventDefault();bin.search({kind,q});setSelected([])}}>
        <input type="search" value={q} onChange={e=>setQ(e.target.value)} placeholder="按名称筛选" aria-label="回收项名称"/>
        <select aria-label="回收类型" value={kind} onChange={e=>{setKind(e.target.value);bin.search({kind:e.target.value,q});setSelected([])}}>
          <option value="">全部类型</option><option value="LIBRARY">知识库</option><option value="FILE">原文件</option><option value="DOCUMENT">库内文档</option>
        </select>
        <button className="button secondary">搜索</button>
        <label><input type="checkbox" checked={!!rows.length&&rows.every(i=>selected.includes(i.id))}
          onChange={e=>setSelected(e.target.checked?Array.from(new Set([...selected,...rows.map(i=>i.id)])):selected.filter(id=>!rows.some(r=>r.id===id)))}/> 本页</label>
        {!!selected.length&&<><button type="button" disabled={busy} className="button secondary" onClick={()=>void act('RESTORE',selected)}>恢复 {selected.length} 项</button>
          <button type="button" disabled={busy} className="text-button" onClick={()=>void act('PURGE',selected)}>永久清除</button></>}
      </form>
      {(tip||bin.error)&&<p role="status">{tip||bin.error}</p>}
      {rows.map(item=><article key={item.id} className="care-item">
        <input type="checkbox" aria-label={'选择'+item.name} checked={selected.includes(item.id)}
          onChange={e=>setSelected(e.target.checked?[...selected,item.id]:selected.filter(id=>id!==item.id))}/>
        <div><b>{item.name}</b><small>{labels[item.kind]} · {new Date(item.createdAt).toLocaleString()} 移入</small></div>
        <small>{new Date(item.expiresAt).toLocaleDateString()} 到期</small>
        <div className="ws-row"><button className="button secondary" disabled={busy} onClick={()=>void act('RESTORE',[item.id])}><RotateCcw size={14}/>恢复</button>
          <button className="icon-button" disabled={busy} aria-label={'永久清除'+item.name} title="永久清除" onClick={()=>void act('PURGE',[item.id])}><Trash2 size={16}/></button></div>
      </article>)}
      {!rows.length&&<div className="ws-empty">{bin.loading?'正在读取…':'没有匹配的回收项'}</div>}
      {bin.data&&<Pager {...bin.data} setPage={bin.setPage}/>}
    </section>
    {can('kb:storage')&&can('document:read')&&<StorageCheck token={token}/>}
  </div>
}

const options={statistics:'资源统计',libraries:'常用知识库',recent:'最近文档',chart:'检索图表'}
export function Preferences({token,retention=false,onLayout}:{token:string;retention?:boolean;onLayout?:(v:string[])=>void}){
  const pref=useResource<Pref>(token,prefs)
  const [open,setOpen]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState('')
  const [days,setDays]=useState(30),[hidden,setHidden]=useState<string[]>(['chart'])
  useEffect(()=>{if(pref.data){
    const layout=JSON.parse(pref.data.layout)
    const items=Array.isArray(layout.hidden)?layout.hidden.filter((i:string)=>Object.hasOwn(options,i)):['chart']
    setHidden(items);setDays(pref.data.retentionDays);onLayout?.(items)
  }},[pref.data,onLayout,open])
  async function save(){
    if(!pref.data)return
    setBusy(true);setError('')
    try{
      const current=await request<Pref>(prefs,{token})
      const latest={...current,...(retention?{retentionDays:days}:{layout:JSON.stringify({...JSON.parse(current.layout),hidden})})}
      await request(prefs,{token,method:'PUT',json:latest})
      pref.refresh();setOpen(false)
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  const title=retention?'保留期限':'自定义概览'
  return <><button className="button secondary" onClick={()=>setOpen(true)}><SlidersHorizontal size={15}/>{title}</button>
    {open&&<Modal title={title} onClose={()=>setOpen(false)}><h2>{title}</h2><div className="care-options flow">
      {retention?<label>新移入项目的保留天数（1 至 365） <input type="number" min={1} max={365} value={days} onChange={e=>setDays(+e.target.value)}/></label>:
        Object.entries(options).map(([key,label])=><label key={key}><input type="checkbox" checked={!hidden.includes(key)}
          onChange={e=>setHidden(e.target.checked?hidden.filter(v=>v!==key):[...hidden,key])}/> {label}</label>)}
      {!retention&&<small>Ctrl K 全局搜索 · Alt U 上传文件 · Alt ← / → 切换页签</small>}
      {(error||pref.error)&&<p role="alert">{error||pref.error}</p>}
    </div><div className="modal-actions"><button className="button primary" disabled={!pref.data||busy} onClick={()=>void save()}>保存</button></div></Modal>}
  </>
}

// 最多保留 8 个业务页面。Activity 在非活动页卸载副作用，暂停定时刷新。
type Tab={key:string;url:string;title:string}
export function WorkTabs({url,title,navigate,children,enabled}:{url:string;title:string;navigate:(s:string)=>void;children:ReactNode;enabled:boolean}){
  const parsed=new URL(url,location.origin)
  const key=parsed.pathname+(parsed.searchParams.get('knowledgeBaseId')||'')+(parsed.searchParams.get('documentId')||'')
  const [tabs,setTabs]=useState<Tab[]>([])
  const bar=useRef<HTMLElement>(null)
  const stored=useRef(new Map<string,ReactNode>())
  const all=enabled?(tabs.some(t=>t.key===key)?tabs.map(t=>t.key===key?{key,url,title}:t):[...tabs,{key,url,title}].slice(-8)):[]
  useLayoutEffect(()=>{
    if(!enabled){stored.current.clear();setTabs([]);return}
    setTabs(old=>{
      const found=old.find(t=>t.key===key)
      if(found)return old.map(t=>t===found?{key,url,title}:t)
      return [...old,{key,url,title}].slice(-8)
    })
  },[key,url,title,enabled])
  useLayoutEffect(()=>{
    if(enabled)stored.current.set(key,children)
    for(const k of stored.current.keys())if(!all.some(t=>t.key===k))stored.current.delete(k)
  })
  useEffect(()=>{
    const move=(e:KeyboardEvent)=>{
      if(!e.altKey||all.length<2||!['ArrowLeft','ArrowRight'].includes(e.key)||document.querySelector('dialog[open]'))return
      e.preventDefault()
      navigate(all[(all.findIndex(t=>t.key===key)+(e.key==='ArrowRight'?1:-1)+all.length)%all.length].url)
    }
    window.addEventListener('keydown',move)
    return()=>window.removeEventListener('keydown',move)
  })
  useLayoutEffect(()=>{
    const host=bar.current
    const active=host?.querySelector<HTMLElement>('[data-selected=true]')
    if(!host||!active)return
    const view=host.getBoundingClientRect(),tab=active.getBoundingClientRect()
    if(tab.right>view.right)host.scrollLeft+=tab.right-view.right+12
    else if(tab.left<view.left)host.scrollLeft-=view.left-tab.left+12
  },[key,all.length,title])
  if(!enabled)return <main className="content" id="main-content">{children}</main>
  return <>{all.length>1&&<nav ref={bar} className="care-tabs" aria-label="已打开的工作页"><PanelsTopLeft size={15}/>{all.map((t,i)=><span key={t.key} data-selected={t.key===key}>
    <button type="button" title={t.title} onClick={()=>navigate(t.url)}>{t.title}</button>
    <button aria-label={'关闭'+t.title} onClick={()=>{
      if(t.key===key)navigate(all[i?i-1:1].url)
      setTabs(all.filter(x=>x.key!==t.key))
    }}><X size={13}/></button></span>)}</nav>}
    {all.map(t=><Activity key={t.key} mode={t.key===key?'visible':'hidden'}><main className="content" id={t.key===key?'main-content':undefined}>{t.key===key?children:stored.current.get(t.key)}</main></Activity>)}</>
}
