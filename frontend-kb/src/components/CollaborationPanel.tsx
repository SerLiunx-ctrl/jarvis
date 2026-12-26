import { useState } from 'react'
import { ArrowLeft, CircleUserRound, RefreshCw, Search, Upload } from 'lucide-react'
import { request, type PageResult } from '../api'
import { message, useCan, usePage, useResource } from '../access'
import { date, Feedback, PageTable } from './AccountPanels'
import { base, Confirm, Filter, form, levels, Pager, Panel, states, Tabs, TextPieces, useAction, useOptions, visibilities, Window, type Doc, type Excerpt, type Library, type Team, type Unit } from './CollabUI'
import { Catalog, Publishing } from './LibraryPublishing'
import { TeamDirectory, unitLabel } from './TeamDirectory'

export { PublicLibraryPanel } from './LibraryPublishing'

interface Grant { id:string; kind:string; label:string; accessLevel:number }
interface Entry { id:string; username:string; name:string; requestedLevel:number; note:string; status:string; createdAt:string; reviewedAt?:string }
const subjects:Record<string,string>={ACCOUNT:'账号',TEAM:'组织',DEPARTMENT:'部门',GROUP:'用户组'}
const progress:Record<string,string>={PENDING:'等待索引',PROCESSING:'索引中',INDEXING:'索引中',FAILED:'索引失败',READY:'已就绪'}

function Requests({token,knowledgeBaseId}:{token:string;knowledgeBaseId?:string}) {
  const data=usePage<Entry>(token,base+'requests',{knowledgeBaseId})
  const action=useAction(token)
  const review=(requestId:string,approve:boolean)=>action.send('POST','requests/review',{requestId,approve},data.refresh,approve?'已授权':'已拒绝')
  return <Panel title={knowledgeBaseId?'访问审批':'我的申请'} hint={knowledgeBaseId?'批准后立即生效，可在协作者中调整角色。':'申请通过后，从协作库进入相应知识库。'}>
    {action.feedback}<PageTable resource={data} headings={[knowledgeBaseId?'申请人':'知识库','角色','理由','提交时间','状态','处理时间','操作']}>
      {r=><tr key={r.id}><td>{knowledgeBaseId?r.username:r.name}</td><td>{levels[r.requestedLevel]}</td><td>{r.note||'—'}</td>
        <td>{date(r.createdAt)}</td><td>{states[r.status]}</td><td>{date(r.reviewedAt)}</td>
        <td>{knowledgeBaseId && r.status==='PENDING'?<div className="co-row">
          <button className="text-button" disabled={action.busy} onClick={()=>review(r.id,true)}>同意</button>
          <button className="text-button iam-danger" disabled={action.busy} onClick={()=>review(r.id,false)}>拒绝</button>
        </div>:'—'}</td></tr>}
    </PageTable>
  </Panel>
}

function Grants({token,library,documentId}:{token:string;library:Library;documentId?:string}) {
  const {knowledgeBaseId,accessLevel}=library
  const list=usePage<Grant>(token,base+'grants',{knowledgeBaseId,documentId})
  const action=useAction(token)
  const [target,setTarget]=useState('ACCOUNT')
  const [team,setTeam]=useState('')
  const teams=useOptions<Team>(token,target==='ACCOUNT'?undefined:'teams')
  const units=useOptions<Unit>(token,team&&target==='UNIT'?'units':undefined,{teamId:team})
  return <Panel title={documentId?'文档白名单':'库级协作者'} hint={documentId?'成员还需拥有库级授权。实际角色取库和文档两者中较低的权限。':'同一对象再次授权将修改该项角色。多条授权同时生效时取最高角色。'}>
    <form className="co-row co-fields" onSubmit={e=>{
      const data=form(e)
      const subject=target==='ACCOUNT'?{username:data.username}:target==='UNIT'?{unitId:data.unitId}:{teamId:team}
      action.send('PUT','grants',{knowledgeBaseId,documentId,accessLevel:Number(data.level),...subject},list.refresh,'授权已更新')
    }}>
      {accessLevel===4 && <label>授权对象<select value={target} onChange={e=>{setTarget(e.target.value);setTeam('')}}>
        <option value="ACCOUNT">账号</option><option value="TEAM">整个组织</option><option value="UNIT">部门或用户组</option>
      </select></label>}
      {target==='ACCOUNT'?<label>用户名<input name="username" required placeholder="完整用户名"/></label>:
        <label>我的组织<select required value={team} onChange={e=>setTeam(e.target.value)}>
          <option value="">请选择组织</option>{teams.rows.filter(t=>t.managed).map(t=><option key={t.id} value={t.id}>{t.name}</option>)}
        </select></label>}
      {target==='UNIT' && <label>分组<select required name="unitId" key={team}>
        <option value="">请选择分组</option>{units.rows.map(u=><option key={u.id} value={u.id}>{unitLabel(u)}</option>)}</select></label>}
      <label>角色<select name="level">{levels.slice(1,documentId?3:accessLevel).map((label,i)=><option key={label} value={i+1}>{label}</option>)}</select></label>
      <button className="button primary" disabled={action.busy}><CircleUserRound size={16}/>保存授权</button>
    </form>
    {(teams.error||units.error) && <p className="co-error">{teams.error||units.error}</p>}
    {action.feedback}
    <PageTable resource={list} headings={['类型','名称','授权角色','操作']}>{r=>
      <tr key={r.id}><td>{subjects[r.kind]}</td><td>{r.label}</td><td>{levels[r.accessLevel]}</td>
        <td>{r.accessLevel<accessLevel?<Confirm title="收回" disabled={action.busy}
          detail={'收回“'+r.label+'”的这项授权，其他来源的授权仍生效。'}
          onConfirm={()=>action.send('DELETE','grants',{grantId:r.id},list.refresh,'已收回授权')}/>:'—'}</td>
      </tr>}</PageTable>
  </Panel>
}

function Visibility({token,library,doc,refresh}:{token:string;library:Library;doc:Doc;refresh:()=>void}) {
  const [restricted,setRestricted]=useState(doc.restricted)
  const action=useAction(token)
  function toggle() {
    action.send('PUT','visibility',{knowledgeBaseId:library.knowledgeBaseId,documentId:doc.documentId,restricted:!restricted},()=>{
      setRestricted(!restricted);refresh()
    },'可见范围已更新')
  }
  return <div className="co-stack">
    <p>此设置只管理团队、知识广场与只读链接的访问。已授权应用的独立访问权限不受影响。</p>
    <div className="co-row"><span className="iam-tag">{restricted?'仅白名单与所有者可见':'继承知识库权限'}</span>
      {restricted?<Confirm title="恢复继承" detail="将清空文档白名单，并允许协作者及有效的公开渠道读取该文档。" onConfirm={toggle} disabled={action.busy}/>:
        <button className="button secondary" onClick={toggle} disabled={action.busy}>设为受限文档</button>}{action.feedback}
    </div>
    {restricted && <Grants token={token} library={library} documentId={doc.documentId}/>}
  </div>
}

function Reading({token,knowledgeBaseId,documentId}:{token:string;knowledgeBaseId:string;documentId:string}) {
  const chunks=usePage<Excerpt>(token,base+'chunks',{knowledgeBaseId,documentId})
  if(chunks.error||chunks.loading||!chunks.data) return <Feedback {...chunks}/>
  return <div className="co-stack"><TextPieces records={chunks.data.records}/><Pager data={chunks.data} go={chunks.setPage}/></div>
}

function Documents({token,library}:{token:string;library:Library}) {
  const {knowledgeBaseId,accessLevel}=library
  const can=useCan()
  const docs=usePage<Doc>(token,base+'documents',{knowledgeBaseId})
  const action=useAction(token)
  const [dialog,setDialog]=useState<{doc:Doc;mode:'read'|'grant'}>()
  const [results,setResults]=useState<Excerpt[]>()
  const [uploading,setUploading]=useState('')
  const search=useAction(token)
  async function upload(files:File[]) {
    let completed=0
    const errors:string[]=[]
    try {
      for(const file of files) {
        setUploading((completed+errors.length+1)+' / '+files.length+' · '+file.name)
        const data=new FormData()
        data.append('knowledgeBaseId',knowledgeBaseId);data.append('file',file)
        try {await request(base+'documents',{method:'POST',token,form:data});completed++}
        catch(e) { errors.push(file.name+'（'+message(e)+'）') }
      }
    } finally {setUploading('');docs.refresh()}
    if(errors.length) throw new Error('已上传 '+completed+' 份，失败 '+errors.length+' 份。'+errors.join('、'))
  }
  return <div className="co-stack">
    {can('kb:search') && <Panel title="协作检索" hint="仅检索当前可读的有效文档。使用你的检索额度，问题会计入库主的检索统计。">
      <form className="co-row co-query" onSubmit={e=>{
        const {question,topK}=form(e)
        setResults(undefined)
        void search.run(()=>request<Excerpt[]>(base+'search',{token,method:'POST',json:{knowledgeBaseId,question,topK:Number(topK)}}),setResults,'')
      }}>
        <input required name="question" aria-label="检索问题" maxLength={1200} placeholder="输入问题搜索可读文档"/>
        <label>条数<input type="number" required name="topK" min={1} max={20} defaultValue={5}/></label>
        <button className="button primary" disabled={search.busy}><Search size={16}/>{search.busy?'检索中…':'检索'}</button>
        {results && <button className="text-button" type="button" onClick={()=>setResults(undefined)}>收起结果</button>}
      </form>
      {search.feedback}
      {results && <TextPieces records={results}/>}
    </Panel>}
    <Panel title="可访问文档" hint="页面仅展示有效期内的文档。上传将使用库所有者的存储与索引额度。"
      actions={<div className="co-row">
        <button className="icon-button" aria-label="刷新文档" onClick={docs.refresh}><RefreshCw size={16}/></button>
        {accessLevel>=2 && can('document:upload') && <label className="button primary co-upload"><Upload size={15}/>上传文档
          <input type="file" multiple disabled={action.busy} onChange={e=>{
            const files=Array.from(e.target.files??[])
            e.target.value=''
            if(files.length) void action.run(()=>upload(files),undefined,'已上传 '+files.length+' 份文档')
          }}/></label>}
      </div>}>
      {uploading && <p role="status">正在上传 {uploading}</p>}{action.feedback}
      <Filter placeholder="按文档名称搜索" search={docs.search}/>
      <PageTable resource={docs} headings={['文档名称','格式','状态','范围','角色','操作']}>{doc=>{
        const payload={knowledgeBaseId,documentId:doc.documentId}
        return <tr key={doc.documentId}><td>{can('chunk:read')?<button className="text-button co-filename" onClick={()=>setDialog({doc,mode:'read'})}>{doc.fileName}</button>:doc.fileName}</td>
          <td>{doc.format}</td><td>{progress[doc.status]||doc.status}</td><td>{doc.restricted?'受限':'继承'}</td><td>{levels[doc.accessLevel]}</td>
          <td><div className="co-row">
            {accessLevel===4 && <button className="text-button" onClick={()=>setDialog({doc,mode:'grant'})}>权限</button>}
            {doc.accessLevel>=2 && can('kb:rebuild') && ['READY','FAILED'].includes(doc.status) &&
              <button className="text-button" disabled={action.busy} onClick={()=>action.send('POST','documents/reindex',payload,docs.refresh,'已提交重建')}>重建</button>}
            {doc.accessLevel>=2 && can('document:delete') && <Confirm title="移除" detail={'从本库移除“'+doc.fileName+'”及其索引，保留所有者的原件。'}
              onConfirm={()=>action.send('DELETE','documents',payload,docs.refresh,'文档引用已移除')} disabled={action.busy}/>}
            {doc.accessLevel<2 && '—'}
          </div></td></tr>
      }}</PageTable>
    </Panel>
    {dialog && <Window title={dialog.doc.fileName} close={()=>setDialog(undefined)}>
      {dialog.mode==='grant'?<Visibility token={token} library={library} doc={dialog.doc} refresh={docs.refresh}/>:
        <Reading token={token} knowledgeBaseId={knowledgeBaseId} documentId={dialog.doc.documentId}/>}
    </Window>}
  </div>
}

function LibraryDetail({token,id,back,embedded}:{token:string;id:string;back:()=>void;embedded:boolean}) {
  const {data,error,loading,refresh}=useResource<PageResult<Library>>(token,base+'libraries',{knowledgeBaseId:id})
  const can=useCan()
  const [tab,select]=useState(embedded?'协作者':'协作文档')
  const library=data?.records[0]
  const level=library?.accessLevel??0
  const tabs=[...(can('document:read')?['协作文档']:[]),...(level>=3?['协作者','访问审批']:[]),...(level===4?['广场与分享']:[])]
  const selected=tabs.includes(tab)?tab:tabs[0]
  return <div className="co-stack">
    {!embedded && <button className="text-button" onClick={back}><ArrowLeft size={16}/>返回协作库</button>}
    <Feedback error={error} loading={loading} refresh={refresh}/>
    {!error && !loading && (!library?<p className="iam-placeholder">找不到可访问的知识库</p>:<>
      <div className="co-head"><h2>{library.name}</h2><span className="iam-tag">{levels[level]}</span></div>
      <Tabs tabs={tabs} selected={selected} select={select}/>
      {selected==='协作文档' && <Documents token={token} library={library}/>}
      {selected==='协作者' && <Grants token={token} library={library}/>}
      {selected==='访问审批' && <Requests token={token} knowledgeBaseId={id}/>}
      {selected==='广场与分享' && <Publishing token={token} library={library} refresh={refresh}/>}
      {!selected && <p className="iam-placeholder">当前账号缺少文档读取权限。</p>}
    </>)}
  </div>
}

function LibraryList({token,open}:{token:string;open:(id:string)=>void}) {
  const items=usePage<Library>(token,base+'libraries')
  return <Panel title="协作库" hint="管理本人知识库的协作权限，或进入他人授权的知识库。">
    <Filter placeholder="按知识库名称搜索" search={items.search}/>
    <PageTable resource={items} headings={['知识库','我的角色','广场范围','更新时间','操作']}>{r=>
      <tr key={r.knowledgeBaseId}><td><button className="text-button" onClick={()=>open(r.knowledgeBaseId)}>{r.name}</button></td>
        <td><span className="iam-tag">{levels[r.accessLevel]}</span></td><td>{visibilities[r.visibility]}</td><td>{date(r.updatedAt)}</td>
        <td><button className="text-button" onClick={()=>open(r.knowledgeBaseId)}>{r.accessLevel>=3?'管理协作':'打开'}</button></td></tr>}
    </PageTable>
  </Panel>
}

export function CollaborationPanel({token,knowledgeBaseId}:{token:string;knowledgeBaseId?:string}) {
  const [tab,select]=useState('协作库')
  const [active,setActive]=useState(()=>new URLSearchParams(location.search).get('knowledgeBaseId')||'')
  const id=knowledgeBaseId||active
  function open(value:string) {
    const url=new URL(location.href)
    if(value) url.searchParams.set('knowledgeBaseId',value)
    else url.searchParams.delete('knowledgeBaseId')
    history.replaceState(history.state,'',url)
    setActive(value)
  }
  return <div className="iam co co-stack">
    {!knowledgeBaseId && <header className="page-heading"><div><h1>共享与协作</h1>
      <p>管理组织、共享知识库和访问申请。</p></div>
      <a className="button secondary" href="/explore" target="_blank" rel="noopener noreferrer">浏览知识广场</a></header>}
    {id?<LibraryDetail key={id} token={token} id={id} back={()=>open('')} embedded={!!knowledgeBaseId}/>:<>
      <Tabs tabs={['协作库','组织与成员','知识广场','我的申请']} selected={tab} select={select}/>
      {tab==='协作库' && <LibraryList token={token} open={open}/>}
      {tab==='组织与成员' && <TeamDirectory token={token}/>}
      {tab==='知识广场' && <Catalog token={token}/>}
      {tab==='我的申请' && <Requests token={token}/>}
    </>}
  </div>
}
