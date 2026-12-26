import { useState } from 'react'
import { Download, HardDrive, RefreshCw } from 'lucide-react'
import { request, type PageResult } from '../api'
import { usePage, useResource, message, useCan, type Log } from '../access'
import { Pager, space } from './WorkspaceReports'

type Index = {name:string; method:string; scans:number; bytes:number; valid:boolean}
type Stats = {published:number;vectorRate:number|null;chunksPerSecond:number;queued:number;running:number;expired:number;bytes:number;vectorVersion:string;
  indexes:Index[];cache:{available:boolean;keys:number;bytes:number;limited:boolean};popular:{knowledgeBaseId:string;searches:number}[]}
type Scan = {checked:number;discovered:number;issues:number;limited:boolean}
const reasons={ORPHAN:'无对应记录',SIZE:'长度异常',MISSING:'原件缺失'}
type Issue = {id:string;objectId:string;location:string;issue:keyof typeof reasons;checkedAt:string;fileName?:string}
export function ClusterPanel({token}:{token:string}){
  const {data,error,refresh}=useResource<Stats>(token,'/admin/knowledge/status',{},30000)
  const cache=data?.cache
  return <section className="care flow">
    <header className="care-setting"><div><b>索引与检索服务</b><small>每 30 秒刷新 · 速率按近五分钟统计 · 发布量包含增量复用</small></div>
      <button className="icon-button" aria-label="刷新集群指标" onClick={refresh}><RefreshCw size={16}/></button></header>
    {error&&<p role="alert">{error}</p>}
    {data&&cache&&<>
      <div className="care-meters">
        <div><small>实际向量化</small><b>{data.vectorRate==null?'不可用':data.vectorRate.toFixed(3)+' 片/秒'}</b></div>
        <div><small>发布切片</small><b>{data.published.toLocaleString()} 片</b></div>
        <div><small>排队 / 执行 / 超时</small><b>{data.queued} / {data.running} / {data.expired}</b></div>
        <div><small>切片表与索引</small><b>{space(data.bytes)}</b></div>
        <div><small>缓存值大小 · 抽样 {cache.keys} 条</small><b>{cache.available?space(cache.bytes):'不可用'}</b></div>
      </div>
      <div className="care-item"><div><b>pgvector {data.vectorVersion}</b><small>{data.indexes.length?'向量索引 · 自 PostgreSQL 统计重置以来':'当前没有 HNSW 或 IVFFlat 索引'}</small></div></div>
      {data.indexes.map(i=><div key={i.name} className="care-item"><div><b>{i.name}</b><small>{i.method} · {space(i.bytes)}</small></div><span>{i.scans} 次扫描</span><span>{i.valid?'可用':'请检查'}</span></div>)}
      <details className="care-option-list"><summary>近七天检索次数前十的知识库</summary>
        {!data.popular.length&&<p>暂无已汇总的检索记录</p>}
        {data.popular.map(r=><div key={r.knowledgeBaseId} className="care-item"><div><small>{r.knowledgeBaseId}</small></div><b>{r.searches} 次</b></div>)}
      </details>
    </>}
  </section>
}
export function StorageCheck({token}:{token:string}){
  const can=useCan()
  const list=usePage<Issue>(token,'/workspace/storage/issues')
  const [busy,setBusy]=useState(false),[error,setError]=useState(''),[scan,setScan]=useState<Scan>(),[tip,setTip]=useState('')
  async function invoke(row?:Issue){
    if(busy||row&&!confirm('确认永久清理此孤立对象？ '+row.objectId))return
    setBusy(true);setError('');setTip('')
    try{
      if(row){
        await request('/workspace/storage/clean',{token,method:'POST',json:{id:row.id,objectId:row.objectId}})
        setScan(undefined);setTip('已提交清理，请重新核查存储确认结果。')
      }else setScan(await request<Scan>('/workspace/storage/scan',{token,method:'POST'}))
      list.setPage(1);list.refresh()
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <section className="care flow">
    <header className="care-setting"><HardDrive size={19}/><div><b>原件存储核查</b><small>核对本地与 S3 对象，含历史版本和回收站。只列出超过 24 小时的孤立对象。</small></div>
      <button className="button secondary" disabled={busy} onClick={()=>void invoke()}>{busy?'核查中…':'开始核查'}</button></header>
    <div className="care-tools">
      <select aria-label="差异类型" onChange={e=>list.search({issue:e.target.value})}>
        <option value="">全部差异</option>{Object.entries(reasons).map(([k,v])=><option key={k} value={k}>{v}</option>)}
      </select>
      {scan&&<small>核对 {scan.checked} 条登记、{scan.discovered} 个对象 · {scan.issues} 处差异{scan.limited?'（仅部分核查）':''}</small>}
      {tip&&<small>{tip}</small>}
    </div>
    {(error||list.error)&&<p role="alert">{error||list.error}</p>}
    {list.data?.records.map(r=><article key={r.id} className="care-item">
      <div><b>{r.fileName||r.objectId}</b><small>{r.location} · {new Date(r.checkedAt).toLocaleString()}</small></div>
      <span>{reasons[r.issue]}</span>
      {r.issue==='ORPHAN'&&can('document:delete')&&<button className="button destructive" disabled={busy} onClick={()=>void invoke(r)}>清理</button>}
    </article>)}
    {list.data&&<Pager {...list.data} setPage={list.setPage}/>}
  </section>
}

// 避免电子表格将用户填写的名称和备注解释为公式。
function csvValue(value:string){
  const text=value||''
  return '"'+((/^\s*[=+@-]/.test(text)?"'":'')+text).replaceAll('"','""')+'"'
}
export function AuditExport({token,filters}:{token:string;filters:Record<string,string>}){
  const [busy,setBusy]=useState(false),[error,setError]=useState('')
  async function save(){
    setBusy(true);setError('')
    try{
      const records=new Map<string,Log>()
      for(let page=1;page<=100;page++){
        const list=await request<PageResult<Log>>('/admin/logs',{token,query:{...filters,page,size:100}})
        if(list.total>10000)throw new Error('超过 10000 条，请缩小筛选范围再导出')
        for(const row of list.records)records.set(row.id,row)
        if(!list.records.length||page*100>=list.total)break
      }
      const rows=[['时间','操作人','操作类型','操作对象','详情'],...Array.from(records.values(),r=>[r.createdAt,r.operator,r.action,r.target,r.detail||''])]
      const blob=new Blob(['\uFEFF',rows.map(r=>r.map(csvValue).join(',')).join('\r\n')],{type:'text/csv;charset=utf-8'})
      const a=document.createElement('a');a.href=URL.createObjectURL(blob);a.download='知识库操作日志.csv';a.click()
      setTimeout(()=>URL.revokeObjectURL(a.href),1000)
    }catch(e){setError(message(e))}finally{setBusy(false)}
  }
  return <div className="care-tools"><button className="button secondary" onClick={()=>void save()} disabled={busy}><Download size={15}/>导出筛选结果</button>{error&&<small role="alert">{error}</small>}</div>
}
