import { useEffect, useState } from 'react'
import { Check, ChevronRight, RefreshCw, Trash2 } from 'lucide-react'
import { api, request, type ApplicationResponse, type KnowledgeBaseSummary, type PageResult } from '../api'
import { useCan } from '../access'
import { Modal } from './Dialogs'
import { Pager, reason, StrategyFields, TargetPicker } from './SearchControls'
import type { Strategy } from './searchApi'
import './ApplicationControls.css'

type Scope = { knowledgeBaseId: string; documentIds: string[] }
type Controls = { appId: string; networks: string[]; strategy: Strategy | null; scopes: Scope[] }
type Key = { keyId: string; name: string; createdAt: string; expiresAt: string | null }
type Delivery = { id: string; event: string; knowledgeBaseId: string; documentId?: string; attempts: number;
  delivered: boolean; error?:string; createdAt: string; lastAttemptAt?: string; nextAttemptAt?: string }
type Trace = { requestId: string; operation: string; elapsedMs: number; keyId?: string; searchIds: string[];
  httpStatus: number; stages: { stage: string; elapsedMs: number }[] }
const base = '/applications/'
const date = (value: string) => new Date(value).toLocaleString('zh-CN', { hour12: false })
type Props = { token: string; appId: string }

export function ApplicationControls({token, application, onClose}: {
  token: string; application: ApplicationResponse; onClose: () => void
}) {
  const can = useCan()
  const props = {token, appId:application.appId}
  const tabs = ['访问策略', '附加密钥', '调用追踪', ...(can('open:webhook') ? ['事件投递'] : [])]
  const [tab,setTab] = useState(tabs[0])
  return <Modal title="应用控制" wide onClose={onClose}>
    <div className="app-controls">
      <h2>应用控制 <small>{application.name}</small></h2>
      <nav aria-label="应用控制">{tabs.map(label => <button key={label} className="text-button" aria-pressed={tab===label}
        onClick={()=>setTab(label)}>{label}</button>)}</nav>
      <div hidden={tab!==tabs[0]}><Access {...props} /></div>
      {tab===tabs[1] && <Keys {...props}/>}
      {tab===tabs[2] && <TraceLookup {...props}/>}
      {tab===tabs[3] && <Deliveries {...props}/>}
    </div>
  </Modal>
}

function Access({token, appId}: Props) {
  const [config,setConfig] = useState<Controls>()
  const [networks,setNetworks] = useState('')
  const [notice,setNotice] = useState('')
  const [error,setError] = useState('')
  const [busy,setBusy] = useState(false)
  const can = useCan()
  useEffect(()=>{
    let live=true
    void request<Controls>(base+'controls',{token,query:{appId}}).then(next=>{
      if(live){ setConfig(next); setNetworks(next.networks.join('\n')) }
    }).catch(e=>{if(live)setError(reason(e))})
    return ()=>{ live=false }
  },[token,appId])
  async function save() {
    if(!config||busy) return
    setBusy(true); setError(''); setNotice('')
    try {
      const data = await request<Controls>(base+'controls',{token,method:'PUT',json:{...config,
        networks:networks.trim().split(/[\s,，]+/).filter(Boolean)}})
      setConfig(data); setNetworks(data.networks.join('\n')); setNotice('访问策略已保存')
    } catch(e){setError(reason(e))} finally{setBusy(false)}
  }
  if(!config) return <p role="status">{error || '正在读取访问策略…'}</p>
  return <div className="ac-stack">
    <fieldset disabled={busy} onChange={()=>setNotice('')}>
      <label>允许的来源 IP 或网段
        <textarea placeholder={'例如 192.168.1.0/24，每行一个，留空不限'} rows={3}
          value={networks} onChange={e=>setNetworks(e.target.value)}/>
      </label>
      <p>依据与服务端建立连接的直接来源地址检查。通过反向代理访问时请核对实际来源。</p>
      <h3>文档范围 · 已限制 {config.scopes.length} 个库</h3>
      {can('kb:list') && can('document:read') ?
        <ScopeList token={token} appId={appId} scopes={config.scopes} onChange={scopes=>{setConfig({...config,scopes});setNotice('')}}/> :
        <p>查看和选择文档需要知识库列表与文档读取权限。</p>}
      <details><summary>默认检索策略</summary>
        <p>留空项继承各知识库配置，单次请求的参数优先。</p>
        <StrategyFields expanded value={config.strategy??{}} onChange={strategy=>{setConfig({...config,strategy});setNotice('')}}/>
        <button type="button" className="text-button" onClick={()=>{setConfig({...config,strategy:null});setNotice('')}}>全部继承</button>
      </details>
    </fieldset>
    {error && <p role="alert">{error}</p>}
    <footer>{notice && <span role="status"><Check size={14}/>{notice}</span>}
      <button type="button" className="button primary" disabled={busy} onClick={()=>void save()}>保存访问策略</button>
    </footer>
  </div>
}

function ScopeList({token,appId,scopes,onChange}:Props & {scopes:Scope[];onChange:(s:Scope[])=>void}){
  const [data,setData]=useState<PageResult<KnowledgeBaseSummary>>()
  const [error,setError]=useState('')
  const [page,setPage]=useState(1)
  const [name,setName]=useState('')
  useEffect(()=>{
    let live=true
    setError(''); setData(undefined)
    const task=setTimeout(()=>void api.listKnowledgeBases(token,{name,appId,page,size:5})
      .then(next=>{if(live)setData(next)}).catch(e=>{if(live)setError(reason(e))}),180)
    return ()=>{ live=false; clearTimeout(task) }
  },[name,page,token,appId])
  return <div className="ac-stack">
    <p>选择「限定文档」后，仅允许读取和检索所选文档。空列表禁止访问全部文档。应用自行上传的文档会加入范围。</p>
    <input type="search" aria-label="筛选已绑定的知识库" placeholder="筛选已绑定的知识库" value={name}
      onChange={e=>{setName(e.target.value);setPage(1)}}/>
    {error && <p role="alert">{error}</p>}
    {data?.total===0 && <p>没有符合条件的已绑定知识库</p>}
    {data?.records.map(b=>{
      const docs=scopes.find(s=>s.knowledgeBaseId===b.id)?.documentIds
      const update=(documentIds?:string[])=>onChange([...scopes.filter(s=>s.knowledgeBaseId!==b.id),
        ...(documentIds?[{knowledgeBaseId:b.id,documentIds}]:[])])
      return <article key={b.id}>
        <header><strong>{b.name}</strong>
          <select aria-label={b.name+' 文档范围'} value={docs?'some':'all'}
            onChange={e=>update(e.target.value==='all'?undefined:[])}>
            <option value="all">全部文档</option><option value="some">限定文档</option>
          </select></header>
        {docs && <><p>{docs.length?'已选 '+docs.length+' 份文档':'尚未选中文档，保存后将禁止读取'}</p>
          <TargetPicker token={token} ids={[b.id]} docs={docs} onChange={selected=>update(selected)} />
        </>}
      </article>
    })}
    <Pager data={data} onPage={setPage}/>
  </div>
}

function Keys({token,appId}:Props){
  const [keys,setKeys]=useState<Key[]>([])
  const [error,setError]=useState('')
  const [name,setName]=useState('')
  const [expires,setExpires]=useState('')
  const [secret,setSecret]=useState('')
  const [busy,setBusy]=useState(false)
  const [revision,refresh]=useState(0)
  useEffect(()=>{
    let live=true
    void request<PageResult<Key>>(base+'keys',{token,query:{appId,page:1,size:20}})
      .then(data=>{if(live)setKeys(data.records)}).catch(e=>{if(live)setError(reason(e))})
    return ()=>{live=false}
  },[token,appId,revision])
  async function act(key?:Key){
    if (busy || (key && !window.confirm('确认立即撤销密钥「'+key.name+'」？'))) return
    setBusy(true); setError('')
    try {
      if(key) await request(base+'keys',{token,method:'DELETE',query:{appId,keyId:key.keyId}})
      else{
        const result=await request<{appKey:string}>(base+'keys',{token,method:'POST',
          json:{appId,name:name.trim(),expiresAt:expires?new Date(expires).toISOString():null}})
        setSecret(result.appKey);setName('');setExpires('')
      }
      refresh(x=>x+1)
    }catch(e){setError(reason(e))}finally{setBusy(false)}
  }
  return <div className="ac-stack">
    <p>可签发 10 个独立密钥。先切换调用方，再撤销旧密钥。主密钥轮换不会撤销附加密钥，应用停用或到期会同时停用全部凭据。</p>
    {secret?<article><strong>请立即保存，仅显示一次</strong><code>{secret}</code>
      <button className="button secondary" onClick={()=>setSecret('')}>我已保存</button></article>:
      <form className="ac-wrap" onSubmit={e=>{e.preventDefault();void act()}}>
        <label>密钥用途<input required maxLength={60} value={name} onChange={e=>setName(e.target.value)} placeholder="例如 生产环境"/></label>
        <label>失效时间（可选）<input type="datetime-local" value={expires} onChange={e=>setExpires(e.target.value)}/></label>
        <button className="button primary" disabled={busy||!name.trim()||keys.length>=10}>创建附加密钥</button>
      </form>}
    {error && <p role="alert">{error}</p>}
    {keys.map(key=><article key={key.keyId}>
      <header><strong>{key.name}</strong><button aria-label={'撤销 '+key.name} className="text-button"
        disabled={busy||!!secret} onClick={()=>void act(key)}><Trash2 size={15}/> 撤销</button></header>
      <code>{key.keyId}</code><p>创建于 {date(key.createdAt)} · {key.expiresAt?date(key.expiresAt)+' 失效':'随应用有效期'}</p>
    </article>)}
  </div>
}

export function TraceLookup({token,appId,initial=''}:Props & {initial?:string}){
  const [id,setId]=useState(initial)
  const [data,setData]=useState<Trace>()
  const [error,setError]=useState('')
  const [busy,setBusy]=useState(false)
  async function load(){
    setBusy(true);setError('');setData(undefined)
    try {setData(await request<Trace>(base+'trace',{token,query:{appId,requestId:id.trim()}}))}
    catch(e){setError(reason(e))}finally{setBusy(false)}
  }
  useEffect(()=>{if(initial)void load()},[initial])
  return <div className="ac-stack">
    {!initial && <form className="ac-wrap" onSubmit={e=>{e.preventDefault();void load()}}>
      <label>请求标识<input type="text" required value={id} placeholder="X-Request-Id 或检索 requestId" onChange={e=>setId(e.target.value)}/></label>
      <button className="button primary" disabled={!id.trim()||busy}>查询</button>
    </form>}
    {error && <p role="alert">{error}</p>}
    {data && <article><header><strong>{data.operation}</strong><small>HTTP {data.httpStatus} · {data.elapsedMs} ms</small></header>
      <code>{data.requestId}</code>
      <p>凭据 · {data.keyId || '主密钥'}</p>
      {data.searchIds.map(key=><code key={key}>检索 · {key}</code>)}
      {data.stages.map((row,i)=><div key={i} className="ac-stage">
        <span>{row.stage}</span><meter value={row.elapsedMs} max={Math.max(data.elapsedMs,row.elapsedMs,1)}/>
        <span>{row.elapsedMs.toFixed(2)} ms</span>
      </div>)}
      <p>检索总耗时包含各召回和排序阶段，缓存命中时只显示本次耗时。</p>
    </article>}
  </div>
}

function Deliveries({token,appId}:Props){
  const [result,setResult]=useState<PageResult<Delivery>>()
  const [page,setPage]=useState(1)
  const [filter,setFilter]=useState('')
  const [error,setError]=useState('')
  const [rev,refresh]=useState(0)
  const [sending,setSending]=useState('')
  useEffect(()=>{
    let live=true
    setError('');setResult(undefined)
    void request<PageResult<Delivery>>(base+'webhook/deliveries',{token,query:{appId,page,size:10,delivered:filter||undefined}})
      .then(data=>{if(live)setResult(data)}).catch(e=>{if(live)setError(reason(e))})
    return ()=>{live=false}
  },[token,appId,page,filter,rev])
  async function retry(deliveryId:string){
    setSending(deliveryId); setError('')
    try{await request(base+'webhook/retry',{token,method:'POST',json:{appId,deliveryId}});refresh(x=>x+1)}
    catch(e){setError(reason(e))}finally{setSending('')}
  }
  return <div className="ac-stack">
    <header>
      <select aria-label="投递状态" value={filter} onChange={e=>{setFilter(e.target.value);setPage(1)}}>
        <option value="">全部投递</option><option value="false">未送达</option><option value="true">已送达</option>
      </select>
      <button className="text-button" onClick={()=>refresh(x=>x+1)}><RefreshCw size={14}/> 刷新</button>
    </header>
    {error && <p role="alert">{error}</p>}
    {result?.total===0 && <p>暂无投递记录。可在应用卡片的「订阅」中配置回调地址。</p>}
    {result?.records.map(d=><article key={d.id}>
      <header><strong>{d.event}</strong><span>{d.delivered?'已送达':d.nextAttemptAt?'待投递':'已停止'} · {d.attempts} 次</span></header>
      <p>{date(d.createdAt)} · {d.error||'事件已生成'}</p>
      <details><summary>投递详情</summary><code>事件 {d.id}</code><code>知识库 {d.knowledgeBaseId}</code>
        {d.documentId&&<code>文档 {d.documentId}</code>}{d.lastAttemptAt&&<p>最近尝试 {date(d.lastAttemptAt)}</p>}
        {d.nextAttemptAt&&<p>下一次尝试 {date(d.nextAttemptAt)}</p>}
      </details>
      {!d.delivered&&d.attempts>0&&<button className="text-button" disabled={!!sending}
        onClick={()=>void retry(d.id)}>重新投递 <ChevronRight size={14}/></button>}
    </article>)}
    <Pager data={result} onPage={setPage}/>
  </div>
}
