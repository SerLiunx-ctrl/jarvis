import { useState } from 'react'
import { Archive, ClipboardCheck, FileText, RefreshCw } from 'lucide-react'
import { useResource, useCan, usePage, message } from '../access'
import { request } from '../api'
import { Modal } from './Dialogs'
import { DocumentPreview } from './DocumentPreview'
import { Pager } from './WorkspaceReports'

type Publication={knowledgeBaseId:string; required:boolean; enforced:boolean}
const labels={ DRAFT:'草稿',PENDING:'待审核',REJECTED:'已驳回',APPROVED:'等待发布',PUBLISHED:'已发布',ARCHIVED:'已归档' }
type Review={knowledgeBaseId:string; documentId:string; name:string; latestVersion:number; indexedVersion?:number;
  state:keyof typeof labels; status:string; revision:string; note?:string; priority:number}
const actions:Record<string,string>={SUBMIT:'提交审核',APPROVE:'审核通过',REJECT:'驳回',ARCHIVE:'归档',REOPEN:'转为草稿'}
const operations:Record<string,string[]>={ DRAFT:['SUBMIT'],REJECTED:['SUBMIT'],PENDING:['APPROVE','REJECT'],ARCHIVED:['REOPEN'],PUBLISHED:['ARCHIVE'] }
export function PublicationPanel({token,knowledgeBaseId,onChanged}:{token:string;knowledgeBaseId:string;onChanged:()=>void}){
  const can=useCan()
  const config=useResource<Publication>(token,'/workspace/publication',{knowledgeBaseId})
  const queue=usePage<Review>(token,'/workspace/reviews',{knowledgeBaseId})
  const [draft,setDraft]=useState<{item:Review; action:string}>()
  const [preview,setPreview]=useState<Review>()
  const [note,setNote]=useState('')
  const [busy,setBusy]=useState(false)
  const [status,setStatus]=useState('')
  const [q,setQ]=useState('')
  const [error,setError]=useState('')
  const policy=config.data
  const enabled=policy?.required||policy?.enforced
  const execute=async()=>{
    if(busy||!policy)return
    setBusy(true);setError('')
    try{
      if(draft) {
        const {item:{documentId,revision},action}=draft
        await request('/workspace/reviews',{token,method:'POST',json:{knowledgeBaseId,documentId,revision,action,note}})
        setDraft(undefined);queue.refresh();onChanged()
      }else{
        await request('/workspace/publication',{token,method:'PUT',json:{...policy,required:!policy.required}})
        config.refresh()
      }
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <div className="care flow">
    <div className="care-setting"><ClipboardCheck size={21}/><div><b>发布前审核</b><small>{policy?.enforced?'敏感信息策略要求审核所有新版本。':'开启后，新文档和替换版本须通过审核。已发布的索引保留到新版本就绪。'}</small></div>
      <button className="button secondary" role="switch" aria-checked={Boolean(enabled)} disabled={!policy||busy||!can('kb:update')||policy.enforced}
        onClick={()=>void execute()}>{enabled?'已开启':'已关闭'}</button>
    </div>
    <form className="care-tools" onSubmit={e=>{e.preventDefault();queue.search({q,state:status})}}>
      <input type="search" placeholder="搜索文档名称" aria-label="文档名称" value={q} onChange={e=>setQ(e.target.value)}/>
      <select aria-label="审核状态" value={status} onChange={e=>{setStatus(e.target.value);queue.search({q,state:e.target.value})}}>
        <option value="">全部审核状态</option>{Object.entries(labels).map(([k,v])=><option key={k} value={k}>{v}</option>)}
      </select>
      <button className="button secondary">筛选</button>
      <button className="icon-button" type="button" aria-label="刷新审核记录" onClick={queue.refresh}><RefreshCw size={16}/></button>
    </form>
    {!draft&&(error||config.error||queue.error)&&<p role="alert">{error||config.error||queue.error}</p>}
    {queue.data?.records.map(r=><article key={r.documentId} className="care-item">
      <FileText size={18}/><div><b>{r.name}</b><small>原件 v{r.latestVersion} · {r.indexedVersion&&r.state!=='ARCHIVED'?'线上 v'+r.indexedVersion:'未上线'}{r.note?' · '+r.note:''}</small></div>
      <span className={'care-label state-'+r.state}>{r.state==='PUBLISHED'&&r.status!=='READY'?'自动发布':labels[r.state]}</span>
      <div className="ws-row">{can('document:download')&&<button className="text-button" onClick={()=>setPreview(r)}>查看原件</button>}
        {can('document:update')&&operations[r.state]?.map(action=>
          <button className="button secondary" disabled={action==='APPROVE'&&!can('kb:rebuild')} key={action}
            onClick={()=>{setDraft({item:r,action});setNote('');setError('')}}>{action==='ARCHIVE'&&<Archive size={14}/>}{actions[action]}</button>)}</div>
    </article>)}
    {!queue.data?.records.length&&<p className="ws-empty">{queue.loading?'正在加载…':'没有匹配的审核记录'}</p>}
    {queue.data&&<Pager {...queue.data} setPage={queue.setPage}/>}
    {preview&&<DocumentPreview token={token} knowledgeBaseId={knowledgeBaseId} documentId={preview.documentId}
      version={preview.latestVersion} onClose={()=>setPreview(undefined)}/>}
    {draft&&<Modal title={actions[draft.action]} onClose={()=>{if(!busy)setDraft(undefined)}}>
      <h2>{actions[draft.action]}</h2>
      <p className="modal-lead">{draft.item.name} · v{draft.item.latestVersion}</p>
      {draft.action==='ARCHIVE'&&<p>归档后，此文档立即退出检索。重新发布需要再次提交审核。</p>}
      <label className="care-note">说明{draft.action==='REJECT'?'（必填）':'（选填）'}<textarea rows={3} maxLength={500} value={note} onChange={e=>setNote(e.target.value)}/></label>
      {error&&<p role="alert">{error}</p>}
      <div className="modal-actions"><button className="button secondary" disabled={busy} onClick={()=>setDraft(undefined)}>取消</button>
        <button className="button primary" disabled={busy||(draft.action==='REJECT'&&!note.trim())} onClick={()=>void execute()}>确认{actions[draft.action]}</button></div>
    </Modal>}
  </div>
}
