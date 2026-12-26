import { useEffect, useState, type FormEvent } from 'react'
import { Plus, RefreshCw, Trash2 } from 'lucide-react'
import { api, request, type KnowledgeDocumentResponse, type PageResult } from '../api'
import { useCan } from '../access'
import { InsightPager, type Scope } from './InsightPager'
import { reason } from './SearchControls'
import { searchApi, type Dataset } from './searchApi'
import './SearchTools.css'
import './RetrievalTuning.css'

const base = '/knowledge-bases/search/tuning'
const monitorUrl = base + '/monitor'
const kinds = { SYNONYM: '同义词', PIN: '置顶', DEMOTE: '降权', HIDE: '屏蔽' }
type Kind = keyof typeof kinds
type Rule = { id?: string; kind: Kind; phrase: string; aliases: string[]; documentId?: string; fileName?: string; enabled: boolean }
type Metric = { runId: string; hitAtK: number; recallAtK: number; mrr: number; p95Ms: number }
const status = { PENDING:'等待评测',RUNNING:'评测中',BASELINE:'基线已建立',PASS:'通过',REGRESSION:'质量下降',FAILED:'评测失败' }
type Monitor = { evaluationId: string; name:string; state:keyof typeof status; message?:string; tolerance:number; checkedAt?:string; baseline?:Metric; latest?:Metric }
const blank: Rule = { kind:'SYNONYM', phrase:'', aliases:[], enabled:true }

export function RetrievalTuning({ token, knowledgeBaseId }: Scope) {
  const can = useCan()
  const [filters,setFilters]=useState({keyword:'',kind:'',page:1})
  const [keyword,setKeyword]=useState('')
  const [result,setResult]=useState<PageResult<Rule>>()
  const [form,setForm]=useState<Rule>(blank)
  const [aliases,setAliases]=useState('')
  const [busy,setBusy]=useState(false)
  const [saving,setSaving]=useState(false)
  const [error,setError]=useState('')
  const [notice,setNotice]=useState('')
  const [name,setName]=useState('')
  const [docPage,setDocPage]=useState(1)
  const [docs,setDocs]=useState<PageResult<KnowledgeDocumentResponse>>()
  const dictionary=form.kind==='SYNONYM'

  useEffect(()=>{
    let active=true
    setBusy(true)
    request<PageResult<Rule>>(base,{token,query:{...filters,kind:filters.kind||undefined,size:10,knowledgeBaseId}})
      .then(page=>{ if(active)setResult(page) })
      .catch(err=>{ if(active)setError(reason(err)) })
      .finally(()=>{ if(active)setBusy(false) })
    return ()=>{ active=false }
  },[token,knowledgeBaseId,filters])

  useEffect(()=>{
    if(dictionary)return
    let active=true
    const handle=window.setTimeout(()=>{
      api.listDocuments(token,knowledgeBaseId,{page:docPage,size:10,name:name.trim()||undefined})
        .then(page=>{ if(active)setDocs(page) }).catch(err=>{ if(active)setError(reason(err)) })
    },250)
    return ()=>{ active=false; window.clearTimeout(handle) }
  },[token,knowledgeBaseId,docPage,name,dictionary])

  function edit(rule: Rule) {
    setForm(rule)
    setAliases(rule.aliases.join('、'))
    setDocPage(1);setName('');setError('');setNotice('')
  }
  async function mutate(rule:Rule,action:'save'|'delete'|'toggle') {
    if(action==='delete' && !window.confirm('确定删除「'+rule.phrase+'」规则？'))return
    setSaving(true);setError('');setNotice('')
    try {
      if(action==='delete')await request(base,{token,method:'DELETE',query:{knowledgeBaseId,ruleId:rule.id}})
      else await request(base,{token,method:'POST',json:{
        knowledgeBaseId,id:rule.id,kind:rule.kind,phrase:rule.phrase,
        aliases:rule.kind==='SYNONYM'?rule.aliases:[],documentId:rule.kind==='SYNONYM'?undefined:rule.documentId,
        enabled:rule.enabled,
      }})
      if(action==='save'||rule.id===form.id)edit(blank)
      setNotice(action==='delete'?'规则已删除。':'规则已保存，后续检索使用新配置。')
      setFilters({...filters,page:action==='delete'&&result?.records.length===1?Math.max(1,filters.page-1):1})
    } catch(err){ setError(reason(err)) } finally {setSaving(false)}
  }

  function submit(event:FormEvent) {
    event.preventDefault()
    void mutate({...form,aliases:aliases.split(/[、，,\n]/).map(t=>t.trim()).filter(Boolean)},'save')
  }

  return <div className="sl-stack retrieval-tuning">
    <div className="sl-layout">
      <form className="sl-card" onSubmit={submit}>
        <div className="sl-spread"><h3>{form.id?'编辑规则':'新建规则'}</h3>
          {form.id&&<button type="button" className="text-button" onClick={()=>edit(blank)}>取消编辑</button>}</div>
        <label>调优方式<select value={form.kind} onChange={e=>setForm({...form,kind:e.target.value as Kind})}>
          {Object.entries(kinds).map(([key,label])=><option key={key} value={key}>{label}</option>)}
        </select></label>
        <label>{dictionary?'主词':'完整检索问题'}<input required maxLength={120} value={form.phrase} placeholder={dictionary?'例如 PVE':'例如 如何配置核显直通'}
          onChange={e=>setForm({...form,phrase:e.target.value})}/></label>
        {dictionary?<><label>别名或翻译<textarea required rows={3} value={aliases} onChange={e=>setAliases(e.target.value)}
          placeholder="Proxmox VE、Proxmox Virtual Environment"/></label>
          <small>使用逗号、顿号或换行分隔，最多 8 个。组内双向匹配，可配置跨语言术语。精确表达式不扩展别名。</small></>:
          <><label>查找文档<input type="search" placeholder="按名称查找本库文档" value={name} onChange={e=>{setName(e.target.value);setDocPage(1)}}/></label>
            <label>目标文档<select required value={form.documentId||''} onChange={e=>setForm({...form,documentId:e.target.value,fileName:docs?.records.find(d=>d.id===e.target.value)?.fileName})}>
              <option value="">请选择文档</option>
              {form.documentId && !docs?.records.some(d=>d.id===form.documentId)&&<option value={form.documentId}>{form.fileName}</option>}
              {docs?.records.map(doc=><option key={doc.id} value={doc.id}>{doc.fileName}</option>)}
            </select></label>
            {docs&&<InsightPager data={docs} busy={saving} onPage={setDocPage}/>}
            <small>完整问题匹配时生效，忽略大小写。置顶该文档的首条有效命中，降权将综合分乘以 0.25，屏蔽在召回前执行。所有规则都遵守授权和筛选。</small></>}
        <label className="sl-option"><input type="checkbox" checked={form.enabled} onChange={e=>setForm({...form,enabled:e.target.checked})}/>启用规则</label>
        <button className="button primary" disabled={saving}>{!form.id&&<Plus size={15}/>}{form.id?'保存修改':'添加规则'}</button>
        {error&&<small role="alert">{error}</small>}{notice&&<small role="status">{notice}</small>}
      </form>
      <section className="sl-card" aria-busy={busy}>
        <div className="sl-spread"><h3>专业词典与排序干预</h3><small>共 {result?.total??0} 条</small></div>
        <form className="rt-filter" onSubmit={e=>{e.preventDefault();setFilters({...filters,page:1,keyword:keyword.trim()})}}>
          <input type="search" aria-label="查询规则" maxLength={120} placeholder="按主词、别名或问题查询" value={keyword} onChange={e=>setKeyword(e.target.value)}/>
          <select aria-label="筛选规则类型" value={filters.kind} onChange={e=>setFilters({...filters,page:1,kind:e.target.value})}>
            <option value="">全部类型</option>{Object.entries(kinds).map(([key,label])=><option key={key} value={key}>{label}</option>)}
          </select>
          <button className="button secondary">搜索</button>
        </form>
        {busy?<small>正在读取规则…</small>:!result?.records.length?<div className="sl-note">{filters.kind||filters.keyword?'没有符合筛选条件的规则。':'添加术语组可以让不同写法指向同一概念。也可以对特定问题调整文档的检索顺序。'}</div>:
          result.records.map(r=><div className="rt-rule" key={r.id}>
            <div><small>{kinds[r.kind]} · {r.enabled?'已启用':'未启用'}</small><h3>{r.phrase}</h3><small>{r.fileName||r.aliases.join(' · ')}</small></div>
            <div className="sl-row">
              <button className="text-button" disabled={saving} onClick={()=>edit(r)}>编辑</button>
              <button className="text-button" disabled={saving} onClick={()=>void mutate({...r,enabled:!r.enabled},'toggle')}>{r.enabled?'停用':'启用'}</button>
              <button className="icon-button" disabled={saving} aria-label={'删除规则 '+r.phrase} onClick={()=>void mutate(r,'delete')}><Trash2 size={15}/></button>
            </div>
          </div>)}
        {result&&result.total>result.size&&<InsightPager data={result} busy={busy} onPage={page=>setFilters({...filters,page})}/>}
      </section>
    </div>
    {can('kb:evaluate')&&<Regression token={token} knowledgeBaseId={knowledgeBaseId}/>}
  </div>
}

function Regression({token,knowledgeBaseId}:Scope) {
  const can=useCan()
  const [statusNow,setStatus]=useState<Monitor|null>()
  const [datasets,setDatasets]=useState<PageResult<Dataset>>()
  const [page,setPage]=useState(1)
  const [selected,setSelected]=useState('')
  const [threshold,setThreshold]=useState('5')
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [epoch,refresh]=useState(0)

  useEffect(()=>{
    let active=true
    const read=async(first:boolean)=>{
      try {
        const monitor=await request<Monitor|null>(monitorUrl,{token,query:{knowledgeBaseId}})
        if(!active)return
        setStatus(monitor)
        if(first){setSelected(monitor?.evaluationId||'');setThreshold(String((monitor?.tolerance??.05)*100))}
      } catch(err){ if(active)setError(reason(err)) }
    }
    void read(true)
    const handle=window.setInterval(()=>{if(!document.hidden)void read(false)},30000)
    return ()=>{active=false;window.clearInterval(handle)}
  },[token,knowledgeBaseId,epoch])
  useEffect(()=>{
    let active=true
    searchApi.datasets(token,page).then(value=>{if(active)setDatasets(value)}).catch(err=>{if(active)setError(reason(err))})
    return ()=>{active=false}
  },[token,page])
  const running=statusNow?.state==='RUNNING'||statusNow?.state==='PENDING'
  async function update(action:'save'|'run'|'accept'|'delete') {
    if(action==='accept'&&!window.confirm('确定将最近的成功报告设为比较基线？'))return
    setError('');setBusy(true)
    try {
      if(action==='delete')await request(monitorUrl,{token,method:'DELETE',query:{knowledgeBaseId}})
      else await request(monitorUrl+(action==='save'?'':'/run'),{token,method:'POST',json:action==='save'?
        {knowledgeBaseId,evaluationId:selected,tolerance:Number(threshold)/100}:{knowledgeBaseId,accept:action==='accept'}})
      refresh(e=>e+1)
    } catch(err){setError(reason(err))} finally {setBusy(false)}
  }
  return <section className="sl-card">
    <div className="sl-spread"><h3>自动回归评测</h3>
      <div className="sl-row">{statusNow&&<strong className={statusNow.state==='REGRESSION'?'rt-warning':''}>{status[statusNow.state]}</strong>}
        <button className="icon-button" aria-label="刷新回归评测" onClick={()=>refresh(e=>e+1)}><RefreshCw size={15}/></button></div>
    </div>
    <small>单库按当前参数评测，首次成功后记录基线。修改评测题、索引或检索配置后自动重跑，按题消耗检索额度。历史报告保存在检索评测中。</small>
    {can('kb:search')&&<form className="rt-filter" onSubmit={e=>{e.preventDefault();void update('save')}}>
      <label>评测集<select required value={selected} onChange={e=>setSelected(e.target.value)}>
        <option value="">请选择评测集</option>
        {statusNow&&!datasets?.records.some(d=>d.evaluationId===statusNow.evaluationId)&&<option value={statusNow.evaluationId}>{statusNow.name}</option>}
        {datasets?.records.map(d=><option key={d.evaluationId} value={d.evaluationId}>{d.name}</option>)}
      </select></label>
      <label>容许下降（百分点）<input type="number" min={0} max={100} step="any" required value={threshold} onChange={e=>setThreshold(e.target.value)}/></label>
      <button className="button primary" disabled={busy||running||!selected}>{statusNow?'保存计划':'启用自动评测'}</button>
    </form>}
    {datasets&&datasets.total>datasets.size&&<InsightPager data={datasets} busy={busy} onPage={p=>{setPage(p);setSelected(statusNow?.evaluationId||'')}}/>}
    {datasets?.total===0&&<small>请先在「检索评测」中建立一组问题并选择预期目标。</small>}
    {statusNow&&<>
      <small>{statusNow.name} · {statusNow.checkedAt?new Date(statusNow.checkedAt).toLocaleString():'尚未运行'}　{statusNow.message}</small>
      {statusNow.baseline&&statusNow.latest&&<div className="rt-metrics">{(['hitAtK','recallAtK','mrr','p95Ms'] as const).map((key,i)=>{
        const start=statusNow.baseline![key], current=statusNow.latest![key], time=key==='p95Ms'
        const fmt=(n:number)=>time?n+' ms':(n*100).toFixed(1)+'%'
        return <div className="sl-note" key={key}><small>{['Hit@K','Recall@K','MRR','P95 耗时'][i]}</small>
          <h3 className={!time&&start-current>statusNow.tolerance+1e-9?'rt-warning':''}>{fmt(current)}</h3><small>基线 {fmt(start)}</small></div>
      })}</div>}
      <div className="sl-row">
        {can('kb:search')&&<><button className="button secondary" disabled={busy||running} onClick={()=>void update('run')}>立即重测</button>
          <button className="button secondary" disabled={busy||running||!statusNow.latest} onClick={()=>void update('accept')}>采用最近报告为基线</button></>}
        <button className="text-button" disabled={busy} onClick={()=>void update('delete')}>停止自动评测</button>
      </div>
    </>}
    {error&&<small role="alert">{error}</small>}
  </section>
}
