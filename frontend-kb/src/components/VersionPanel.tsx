import {useEffect,useState} from 'react'
import {ArrowDownToLine, FileArchive, Plus, Trash2} from 'lucide-react'
import {request, type PageResult} from '../api'
import {useCan} from '../access'
import {message,Pager,space} from './WorkspaceReports'
import {Modal} from './Dialogs'

const base='/library-versions'
type Snapshot={id:string;label:string;published:boolean;sizeBytes:number;documents:number;createdAt:string}
type Diff={revision:string;settingsChanged:boolean;added:string[];removed:string[];changed:string[]}
type Restored={knowledgeBaseId:string;documents:number;chunks:number;warnings:string[]}
const detail='/workspace/libraries/detail?knowledgeBaseId='
function report(r:Restored){return `已恢复 ${r.documents} 份文档、${r.chunks} 个切片。${r.warnings.join(' ')}`}

export function ImportLibrary({token}:{token:string}){
  const can=useCan()
  const [open,setOpen]=useState(false)
  const [result,setResult]=useState<Restored>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  if(!['kb:transfer','kb:create','kb:strategy','document:upload','chunk:edit'].every(k=>can(k)))return null
  async function upload(form:FormData){
    setBusy(true);setError('')
    try{setResult(await request<Restored>(base+'/import',{token,method:'POST',form}))}
    catch(e){setError(message(e))}finally{setBusy(false)}
  }
  function close(){if(result)location.assign(detail+result.knowledgeBaseId);else if(!busy)setOpen(false)}
  return <><button className="button secondary" onClick={()=>{setOpen(true);setError('')}}><FileArchive size={16}/>导入知识库</button>
    {open&&<Modal title="导入知识库" onClose={close}><h2>导入知识库</h2>
      {result?<><p className="ws-note">{report(result)}</p><a className="button primary" href={detail+result.knowledgeBaseId}>打开新知识库</a></>:<>
        <p className="modal-lead">选择 Jarvis 导出的 ZIP 包。新库默认关闭应用访问，原库授权与共享关系不会导入。</p>
        <form className="modal-form" onSubmit={e=>{e.preventDefault();void upload(new FormData(e.currentTarget))}}>
          <label>新库名称<input required name="name" maxLength={100}/></label><label>迁移包<input type="file" required name="file" accept=".zip"/></label>
          {error&&<p className="ws-error" role="alert">{error}</p>}
          <button className="button primary" disabled={busy}>{busy?'正在校验并导入…':'导入并创建'}</button>
        </form></>}
    </Modal>}</>
}

export function VersionPanel({token,knowledgeBaseId,onChanged}:{token:string;knowledgeBaseId:string;onChanged:()=>void}){
  const can=useCan()
  const all=(...keys:string[])=>keys.every(k=>can(k))
  const exportable=all('kb:transfer','document:read','chunk:read','document:download')
  const writable=all('kb:versions','kb:update','kb:strategy','document:upload','document:delete','document:update','chunk:edit')
  const [page,setPage]=useState(1)
  const [refresh,setRefresh]=useState(0)
  const [pageData,setPageData]=useState<PageResult<Snapshot>>()
  const [diff,setDiff]=useState<{versionId:string;data:Diff}>()
  const [error,setError]=useState('')
  const [info,setInfo]=useState('')
  const [busy,setBusy]=useState(false)
  const [label,setLabel]=useState('')
  const list=can('kb:versions')
  useEffect(()=>{
    if(!list)return
    let live=true
    void request<PageResult<Snapshot>>(base,{token,query:{page,knowledgeBaseId}})
      .then(p=>{if(live){setPageData(p);if(!p.records.length&&page>1)setPage(page-1)}}).catch(e=>{if(live)setError(message(e))})
    return ()=>{live=false}
  },[token,list,page,knowledgeBaseId,refresh])
  async function act(action:'create'|'diff'|'apply'|'delete'|'export',versionId?:string,publish=false){
    const query={knowledgeBaseId,versionId}
    if(action==='apply'&&!confirm('当前库的文档引用、属性、配置和索引会被此版本覆盖。请先为需要保留的内容创建快照。开启审核或敏感保护时将重新送审或索引，不直接发布历史切片。确认继续？'))return
    if(action==='delete'&&!confirm('永久删除本次快照？当前使用的文档与索引会保留。'))return
    setBusy(true);setError('');setInfo('')
    try{
      if(action==='export'){
        const zip=await request<Blob>(base+'/export',{token,query,binary:true})
        const link=document.createElement('a')
        link.href=URL.createObjectURL(zip);link.download='jarvis-'+(versionId||knowledgeBaseId)+'.zip'
        link.click();setTimeout(()=>URL.revokeObjectURL(link.href),30000)
        return
      }
      if(action==='diff'&&versionId){
        setDiff({versionId,data:await request<Diff>(base+'/diff',{token,query})});return
      }
      if(action==='create'){
        await request(base,{token,method:'POST',json:{knowledgeBaseId,label}});setLabel('');setPage(1);setInfo('快照已保存')
      }else if(action==='apply'){
        const r=await request<Restored>(base+'/apply',{token,method:'POST',json:{...query,publish,revision:diff?.data.revision}})
        setInfo(report(r));onChanged()
      }else if(action==='delete')await request(base,{token,method:'DELETE',query})
      setRefresh(r=>r+1);setDiff(undefined)
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <section className="ws-panel flow">
    <div className="ws-row ws-between"><h3>版本与迁移</h3>
      {exportable&&<button className="button secondary" onClick={()=>void act('export')} disabled={busy}><ArrowDownToLine size={15}/>导出当前库</button>}
    </div>
    <p className="modal-lead">快照保存原文件、配置和已发布的切片，按压缩后大小计入存储。发布或回滚前需先查看差异。</p>
    {all('kb:versions','document:read','chunk:read','document:download')&&<form className="ws-row" onSubmit={e=>{e.preventDefault();void act('create')}}>
      <input aria-label="版本说明" placeholder="版本说明，例如 12 月发布版" required value={label} maxLength={100} onChange={e=>setLabel(e.target.value)}/>
      <button disabled={busy||!label.trim()} className="button primary"><Plus size={15}/>创建快照</button></form>}
    {error&&<p className="ws-error" role="alert">{error}</p>}{info&&<p className="ws-note" role="status">{info}</p>}
    {pageData?.records.map(v=><article className="flow-version" key={v.id}><div className="ws-row ws-between">
      <div><strong>{v.label}</strong> {v.published&&<span className="flow-pill">上次发布</span>}<small>{new Date(v.createdAt).toLocaleString('zh-CN')} · {v.documents} 份文档 · {space(v.sizeBytes)}</small></div>
      <div className="ws-row">
        {can('document:read')&&<button className="text-button" disabled={busy} onClick={()=>void act('diff',v.id)}>查看差异</button>}
        {exportable&&<button className="text-button" disabled={busy} onClick={()=>void act('export',v.id)}>导出</button>}
        {!v.published&&can('kb:update')&&<button className="icon-button" disabled={busy} aria-label="删除版本" onClick={()=>void act('delete',v.id)}><Trash2 size={15}/></button>}
      </div></div>
      {diff?.versionId===v.id&&<section className="flow-diff"><strong>应用后变更</strong> · {diff.data.settingsChanged?'配置将更新':'配置一致'}
        {([['added','新增'],['removed','移除'],['changed','恢复']] as const).map(([k,title])=><p key={k}>{title} {diff.data[k].length} 份　{diff.data[k].join('、')}</p>)}
        <div className="ws-row">{writable&&<><button className="button primary" disabled={busy} onClick={()=>void act('apply',v.id,true)}>发布此版本</button>
          <button className="button secondary" disabled={busy} onClick={()=>void act('apply',v.id)}>回滚到此版本</button></>}
          <button className="text-button" onClick={()=>setDiff(undefined)} disabled={busy}>收起</button>
        </div></section>}
    </article>)}
    {pageData&&!pageData.total&&<p className="ws-empty">暂无快照</p>}
    {pageData&&<Pager page={page} total={pageData.total} size={20} setPage={p=>{setPage(p);setDiff(undefined)}}/>}
  </section>
}
