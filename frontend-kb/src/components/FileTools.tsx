import { useCan } from '../access'
import { useEffect, useState } from 'react'
import { RotateCcw, Save } from 'lucide-react'
import { api, request, type AccountFileResponse, type PageResult } from '../api'
import { Modal } from './Dialogs'
import { message, Pager, space } from './WorkspaceReports'

interface Version {version:number;fileName:string;sizeBytes:number;sha256:string|null;createdAt:string}

export async function findDuplicate(token:string,file:File) {
  if(!globalThis.crypto?.subtle || file.size>64*1024*1024)return
  const hash=await crypto.subtle.digest('SHA-256',await file.arrayBuffer())
  const sha256=[...new Uint8Array(hash)].map(byte=>byte.toString(16).padStart(2,'0')).join('')
  return (await api.listFiles(token,{sha256,size:1})).records[0]
}

import { OnlineText } from './FlowPanels'

export function FileTools({token,file,onClose,onChanged}:{
  token:string;file:AccountFileResponse;onClose:()=>void;onChanged:()=>void
}) {
  const [value,setValue]=useState(file)
  const can = useCan()
  const [folder,setFolder]=useState(file.folder)
  const [tags,setTags]=useState(file.tags.join('，'))
  const [history,setHistory]=useState<PageResult<Version>>()
  const [page,setPage]=useState(1)
  const [error,setError]=useState('')
  const [notice,setNotice]=useState('')
  const [busy,setBusy]=useState(false)
  useEffect(()=>{
    let active=true
    void request<PageResult<Version>>('/files/versions',{token,query:{fileId:file.id,page,size:5}})
      .then(result=>{if(active)setHistory(result)}).catch(e=>{if(active)setError(message(e))})
    return ()=>{active=false}
  },[token,file.id,value.currentVersion,page])
  async function save(action:'organize'|'restore'|'replace',payload?:File|number) {
    if(busy)return
    if(action!=='organize'&&!confirm(`将保留当前版本并重新索引 ${value.referenceCount} 份引用。确认${action==='restore'?'恢复历史版本':'替换原件'}？`))return
    setBusy(true);setError('');setNotice('')
    try {
      const form=new FormData()
      form.append('fileId',file.id)
      if(payload instanceof File)form.append('file',payload)
      const result=await request<AccountFileResponse>('/files/'+action,{token,method:action==='organize'?'PUT':'POST',
        ...(action==='replace'?{form}:{json:action==='restore'?{fileId:file.id,version:payload}:
          {fileId:file.id,folder,tags:tags.split(/[,，]/).map(t=>t.trim()).filter(Boolean)}})})
      setNotice(action==='organize'?'归类已保存':result.currentVersion===value.currentVersion?'原件内容相同，已跳过':'已切换到版本 '+result.currentVersion)
      setValue(result);setPage(1);onChanged()
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <Modal title="文件归类与版本" wide onClose={()=>{if(!busy)onClose()}}>
    <h2>文件归类与版本</h2>
    <p className="modal-lead ws-break">{value.fileName} · {space(value.sizeBytes)} · 当前版本 v{value.currentVersion}</p>
    <form className="modal-form" onSubmit={e=>{e.preventDefault();void save('organize')}}>
      <label>文件夹<input maxLength={160} placeholder="根目录，例如 产品/手册" value={folder} onChange={e=>setFolder(e.target.value)}/></label>
      <label>标签<input placeholder="用逗号分隔，最多 20 个" value={tags} onChange={e=>setTags(e.target.value)}/></label>
      <div className="ws-row ws-between">
        {can('document:upload') && <label className="button secondary ws-upload">替换原文件<input type="file" disabled={busy} onChange={e=>{
          const newFile=e.target.files?.[0]
          e.target.value=''
          if(newFile)void save('replace',newFile)
        }}/></label>}
        <button type="submit" className="button primary" disabled={busy}><Save size={15}/>保存归类</button>
      </div>
    </form>
    {notice&&<p role="status" className="ws-note">{notice}</p>}
    {error&&<p role="alert" className="ws-error">{error}</p>}
    <OnlineText token={token} fileId={file.id} format={value.format} key={file.id} onSaved={version=>{setValue(v=>({...v,currentVersion:version}));setPage(1);onChanged()}}/>
    <div className="ws-section"><h3>历史版本</h3>
      <small>替换时请选择同格式文件。当前版本有人工维护的切片时，先在对应库恢复自动切分。</small>
      {history?.records.map(v=><div key={v.version} className="ws-task">
        <div><strong>v{v.version} · {v.fileName}</strong><small>{space(v.sizeBytes)} · {new Date(v.createdAt).toLocaleString('zh-CN')}</small></div>
        <button className="text-button" disabled={busy} onClick={()=>void save('restore',v.version)}><RotateCcw size={15}/>恢复</button>
      </div>)}
      {history?.total===0&&<p className="ws-empty">暂无历史版本</p>}
      {history&&history.total>5&&<Pager page={page} size={5} total={history.total} setPage={setPage}/>}
    </div>
  </Modal>
}

interface Sample {content:string; headingPath:string|null;pageNumber?:number;sheetName?:string;cellRange?:string}
export function SplitPreview({token,libraryId,files,length,overlap}:{
  token:string;libraryId:string;files:File[];length:string;overlap:string
}){
  const [target,setTarget]=useState(0)
  const [smart,setSmart]=useState(false)
  const [result,setResult]=useState<PageResult<Sample>>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const file=files[target]
  useEffect(()=>{setResult(undefined);setError('')},[file,length,overlap,smart,libraryId])
  useEffect(()=>{if(target>=files.length)setTarget(0)},[files.length,target])
  async function preview(page:number){
    if(!file)return
    setBusy(true);setError('')
    try{
      const form=new FormData()
      form.append('knowledgeBaseId',libraryId);form.append('file',file)
      if(length)form.append('chunkSizeCharacters',length)
      if(overlap)form.append('chunkOverlapCharacters',overlap)
      if(smart)form.append('smart','true')
      form.append('page',String(page));form.append('size','4')
      setResult(await request<PageResult<Sample>>('/knowledge-bases/documents/preview',{token,method:'POST',form}))
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  if(!file)return null
  return <div className="ws-preview"><div className="ws-row">
    {files.length>1&&<select aria-label="预览文件" disabled={busy} value={target} onChange={e=>setTarget(Number(e.target.value))}>
      {files.map((f,i)=><option value={i} key={i}>{f.name}</option>)}</select>}
    <button type="button" className="button secondary" disabled={busy} onClick={()=>void preview(1)}>{busy?'正在切分…':'预览切片'}</button>
    <label className="mc-check"><input type="checkbox" checked={smart} disabled={busy} onChange={e=>setSmart(e.target.checked)}/>按智能配置预览</label>
    <small>{smart?'每次翻页可能调用模型并消耗识别额度，不保存文件或向量':'仅解析，不保存文件或生成向量'}</small></div>
    {error&&<p role="alert" className="ws-error">{error}</p>}
    {result&&<div className="ws-panel">
      {result.records.map((p,i)=><div className="ws-piece" key={i}>
        <strong>#{(result.page-1)*4+i+1} {p.headingPath} · {Array.from(p.content).length} 字符</strong><p>{p.content}</p>
      </div>)}
      <Pager page={result.page} size={4} total={result.total} setPage={p=>{if(!busy)void preview(p)}}/>
    </div>}
  </div>
}
