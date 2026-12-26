import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { Check, CircleAlert, Search, X } from 'lucide-react'
import { request, type PageResult } from '../api'
import { message } from '../access'
import './Collaboration.css'

export const base = '/collaboration/'
export const levels = ['未加入', '只读', '编辑', '管理员', '所有者']
export const visibilities = { PRIVATE: '仅协作', LISTED: '公开目录', PUBLIC: '公开正文' }
export const states: Record<string, string> = { PENDING: '待审批', APPROVED: '已同意', REJECTED: '已拒绝' }
export interface Library { knowledgeBaseId: string; name: string; accessLevel: number; description: string; visibility: keyof typeof visibilities; updatedAt: string }
export interface Doc { documentId: string; fileName: string; format: string; status: string; restricted: boolean; accessLevel: number }
export interface Team { id: string; name: string; owner: string; members: number; managed: boolean }
export interface Unit { id: string; name: string; kind: string; members: number }
export interface Excerpt { content: string; fileName: string; headingPath?: string; chunkIndex: number; pageNumber?: number; cellRange?: string; sheetName?: string }

export function form(event: FormEvent<HTMLFormElement>) {
  event.preventDefault()
  return Object.fromEntries(new FormData(event.currentTarget)) as Record<string, string>
}

export function useAction(token?: string) {
  const [error, setError] = useState('')
  const [success, setSuccess] = useState('')
  const [busy, setBusy] = useState(false)
  const active = useRef(false)
  useEffect(() => {
    if (success) {
      const timeout = window.setTimeout(() => setSuccess(''), 3000)
      return () => window.clearTimeout(timeout)
    }
  }, [success])
  const run = async <T,>(job: () => Promise<T>, done?: (value:T) => void, note = '已保存') => {
    if (active.current) return
    active.current = true
    setError(''); setSuccess(''); setBusy(true)
    try { const result = await job(); done?.(result); setSuccess(note) }
    catch (cause) { setError(message(cause)) }
    finally { active.current = false; setBusy(false) }
  }
  const send = (method:'PUT'|'POST'|'DELETE', endpoint:string, payload:Record<string,string|boolean|number|undefined>, done?:()=>void, note?:string) =>
    run(() => request(base+endpoint, { method, token, ...(method==='DELETE'?{ query: payload }:{ json: payload }) }), done, note)
  const feedback = error ? <p className="co-error" role="alert"><CircleAlert size={15}/>{error}</p>
    : success ? <p className="co-success" role="status"><Check size={15}/>{success}</p> : null
  return { send, run, busy, feedback }
}

export function useOptions<T>(token:string, path?:string, query?:Record<string,string>, revision=0) {
  const [rows,setRows]=useState<T[]>([])
  const [error,setError]=useState('')
  const serialized=JSON.stringify(query ?? {})
  useEffect(() => {
    let mounted=true
    setRows([]);setError('')
    async function load() {
      if(!path) return
      const all:T[]=[]
      for(let page=1;mounted;page++) {
        const result=await request<PageResult<T>>(base+path,{ token, query:{...JSON.parse(serialized),page,size:100} })
        all.push(...result.records)
        if(!result.records.length || all.length>=result.total) break
      }
      if(mounted) setRows(all)
    }
    void load().catch(cause => { if(mounted) setError(message(cause)) })
    return ()=>{mounted=false}
  },[token,path,serialized,revision])
  return {rows,error}
}

export function Panel({ title, hint, actions, children }: {title:string; hint?:string; actions?:ReactNode; children:ReactNode}) {
  return <section className="co-panel">
    <header className="co-head"><div><h2>{title}</h2>{hint && <p>{hint}</p>}</div>{actions}</header>
    {children}
  </section>
}

export function Filter({placeholder,search,children}: {placeholder:string; search:(fields:Record<string,string>)=>void;children?:ReactNode}) {
  return <form className="co-row co-filter" onSubmit={event=>search(form(event))}>
    <input type="search" name="name" placeholder={placeholder} aria-label={placeholder} maxLength={100}/>
    {children}<button className="button secondary"><Search size={15}/>搜索</button>
  </form>
}

export function Tabs({tabs,selected,select}:{tabs:string[];selected:string;select:(tab:string)=>void}) {
  return <nav className="co-tabs" aria-label="切换协作功能">{tabs.map(tab=>
    <button key={tab} type="button" aria-current={tab===selected?'page':undefined} onClick={()=>select(tab)}>{tab}</button>)}</nav>
}

export function Window({title,children,close}:{title:string;children:ReactNode;close:()=>void}) {
  const ref=useRef<HTMLDialogElement>(null)
  useEffect(()=>{
    const el=ref.current
    el?.showModal()
    return ()=>el?.close()
  },[])
  return <dialog className="iam co co-window" aria-label={title} ref={ref} onCancel={e=>{e.preventDefault();close()}}>
    <header className="co-head"><h2>{title}</h2><button className="icon-button" aria-label="关闭" onClick={close}><X size={16}/></button></header>
    {children}
  </dialog>
}

export function Confirm({title,detail,onConfirm,disabled}:{title:string;detail:string;onConfirm:()=>void;disabled?:boolean}) {
  const [open,setOpen]=useState(false)
  return <><button type="button" className="text-button iam-danger" disabled={disabled} onClick={()=>setOpen(true)}>{title}</button>
    {open && <Window title={title} close={()=>setOpen(false)}>
      <div className="co-stack"><p>{detail}</p><div className="co-row">
        <button className="button secondary" onClick={()=>setOpen(false)}>取消</button>
        <button className="button primary" onClick={()=>{setOpen(false);onConfirm()}}>确认{title}</button>
      </div></div></Window>}
  </>
}

export function TextPieces({records}:{records:Excerpt[]}) {
  return <div className="co-pieces">{records.length? records.map((r,i)=><article key={i}>
    <header><strong>{r.fileName}</strong><span>#{r.chunkIndex+1}{r.pageNumber?' · 第 '+r.pageNumber+' 页':''} {r.sheetName} {r.cellRange}</span></header>
    {r.headingPath && <h4>{r.headingPath}</h4>}
    <p>{r.content}</p>
  </article>):<p className="iam-placeholder">暂无可见内容</p>}</div>
}

export function Pager({data,go,busy}:{data:PageResult<unknown>;go:(p:number)=>void;busy?:boolean}) {
  const pages=Math.max(1,Math.ceil(data.total/data.size))
  return <footer className="co-page"><span>共 {data.total} 条</span>
    <button className="button secondary" disabled={busy||data.page===1} onClick={()=>go(data.page-1)}>上一页</button>
    <span>{data.page} / {pages}</span>
    <button className="button secondary" disabled={busy||data.page>=pages} onClick={()=>go(data.page+1)}>下一页</button></footer>
}
