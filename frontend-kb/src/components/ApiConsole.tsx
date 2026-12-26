import { useEffect, useRef, useState, type ComponentType, type FormEvent } from 'react'
import { Play, RotateCcw, Terminal } from 'lucide-react'
import { apiGroups, apiPath, type ApiEndpoint } from './apiDocumentation'
import { example, type Language, type Sample } from './apiConsoleExamples'
import './ApiConsole.css'

interface Props {
  endpoint: ApiEndpoint
  select: (endpoint: ApiEndpoint) => void
  Code: ComponentType<{ value:string; language:string; label:string }>
}

interface Reply { requestId:string|null;status:number; duration:number; text:string; ok:boolean }
const endpoints = apiGroups.flatMap(group=>group.endpoints)
const codes:Language[]=['cURL','Python','Node.js']
const mutations = new Set(['knowledge-bases-create','knowledge-bases-update','knowledge-bases-delete',
  'documents-upload','documents-import','documents-reindex','documents-delete'])
const apiRoot = (import.meta.env.VITE_API_BASE_URL?.trim() || '/api').replace(/\/+$/, '')

export function ApiConsole({endpoint,select,Code}: Props) {
  const [revision,setRevision] = useState(0)
  const appId=useRef<HTMLInputElement>(null)
  const appKey=useRef<HTMLInputElement>(null)
  function clear() {
    if(appId.current) appId.current.value=''
    if(appKey.current) appKey.current.value=''
    setRevision(n=>n+1)
  }
  useEffect(()=>{
    window.addEventListener('pagehide',clear)
    return ()=>window.removeEventListener('pagehide',clear)
  },[])
  return <section className="api-docs-guide api-console" id="console">
    <header className="api-docs-section-title">
      <span><Terminal size={19} aria-hidden="true"/></span>
      <div><h2>在线调试台</h2><p>向当前服务发送真实请求，消耗应用额度。请使用专用测试应用并限制授权范围。</p></div>
    </header>
    <div className="api-console-fields">
      <label>X-App-Id<input ref={appId} autoComplete="off" spellCheck={false} placeholder="应用标识"/></label>
      <label>X-App-Key<input ref={appKey} type="password" autoComplete="new-password" placeholder="输入测试应用密钥"/></label>
      <button className="api-docs-button" type="button" onClick={clear}>清空凭据与请求</button>
    </div>
    <p>凭据只保留在本页输入框中。代码示例使用环境变量，上传文件请放到命令执行目录。</p>
    <label>选择接口<select value={endpoint.id} onChange={e=>select(endpoints.find(v=>v.id===e.target.value)!)}>
      {apiGroups.map(group=><optgroup key={group.id} label={group.title}>{group.endpoints.map(v=>
        <option key={v.id} value={v.id}>{v.method} · {v.title}</option>)}</optgroup>)}
    </select></label>
    <ConsoleRequest key={endpoint.id+revision} endpoint={endpoint} Code={Code}
      credentials={()=>[appId.current?.value.trim()||'',appKey.current?.value.trim()||'']}
      reset={()=>setRevision(n=>n+1)}/>
  </section>
}

function ConsoleRequest({endpoint,credentials,reset,Code}:Pick<Props,'endpoint'|'Code'>&{credentials:()=>[string,string];reset:()=>void}) {
  const [body,setBody] = useState(JSON.stringify(endpoint.body,null,2)??'')
  const [files,setFiles] = useState<File[]>([])
  const batch=endpoint.id==='documents-import'
  const [key,setKey] = useState('')
  const [language,setLanguage] = useState<Language>('cURL')
  const [fields,setFields] = useState<Record<string,string>>(()=>Object.fromEntries(
    Object.entries(endpoint.query??endpoint.form??{}).filter(([k])=>k!=='file'&&k!=='files').map(([k,v])=>[k,String(v)])))
  const [reply,setReply] = useState<Reply>()
  const [error,setError] = useState('')
  const [busy,setBusy] = useState(false)
  const [confirmed,setConfirmed] = useState(false)
  const current=useRef<AbortController|null>(null)
  useEffect(()=>()=>current.current?.abort(),[])
  const values=Object.fromEntries(Object.entries(fields).filter(([,value])=>value.trim()!==''))
  const query=endpoint.query?new URLSearchParams(values).toString():''
  const path=apiPath(endpoint)+(query?'?'+query:'')
  const url=new URL(apiRoot+path.slice('/api'.length),location.origin)
  const writing=mutations.has(endpoint.id)
  const sample:Sample={method:endpoint.method,path,json:endpoint.body?body:undefined,fields:endpoint.form?values:undefined,
    fileName:files[0]?.name,batchFiles:batch?files.map(f=>f.name):undefined,idempotencyKey:key.trim()}
  async function execute(event:FormEvent) {
    event.preventDefault()
    if(current.current) return
    setError('');setReply(undefined)
    const [id,secret]=credentials()
    if(!id||!secret) return setError('请先填写应用标识和密钥。')
    if(url.username||url.password||url.hash||url.origin!==location.origin||
      (url.protocol!=='https:' && !['localhost','127.0.0.1','[::1]'].includes(url.hostname))) {
      return setError('在线请求仅支持同源 HTTPS 服务或本机开发代理，请使用下方代码从服务端调试。')
    }
    if(writing&&!confirmed) return setError('请确认此操作会修改数据。')
    const headers:Record<string,string>={'X-App-Id':id,'X-App-Key':secret,Accept:'application/json'}
    let payload:string|FormData|undefined
    if(endpoint.body) {
      try {
        const parsed=JSON.parse(body)
        if(!parsed||typeof parsed!=='object'||Array.isArray(parsed)) throw new Error()
      } catch {return setError('请求体须为有效的 JSON 对象。')}
      headers['Content-Type']='application/json';payload=body
    }
    if(endpoint.form) {
      if(!files.length||files.length>20) return setError('请选择 1 至 20 份文件。')
      payload=new FormData()
      for(const [name,value] of Object.entries(values)) payload.set(name,value)
      for (const file of files) payload.append(batch?'files':'file',file)
      if(key.trim()) headers['Idempotency-Key']=key.trim()
    }
    const controller=new AbortController()
    current.current=controller
    setBusy(true)
    const start=performance.now()
    const timer=window.setTimeout(()=>controller.abort(),60000)
    try {
      const response=await fetch(url,{method:endpoint.method,headers,body:payload,cache:'no-store',
        signal:controller.signal,redirect:'error',credentials:'omit',referrerPolicy:'no-referrer'})
      const raw=await response.text()
      let text=raw
      let ok=false
      try {const json=JSON.parse(raw);text=JSON.stringify(json,null,2);ok=response.ok&&json?.code===200}
      catch {text=raw||'无响应正文'}
      setReply({requestId:response.headers.get('X-Request-Id'),status:response.status,duration:Math.round(performance.now()-start),ok,
        text:text.replaceAll(secret,'[密钥已隐藏]')})
    } catch {
      setError(controller.signal.aborted?'已停止等待响应。写操作可能已经生效，请先检查再重试。':'请求未完成，请检查代理和服务状态。调试台不会跟随重定向。')
    } finally {
      window.clearTimeout(timer);current.current=null;setBusy(false);setConfirmed(false)
    }
  }
  return <>
    <div className="api-console-path"><span className={'api-docs-method api-docs-method--'+endpoint.method.toLowerCase()}>{endpoint.method}</span>
      <code>{url.origin+url.pathname}</code><a href={'#'+endpoint.id}>查看字段</a></div>
    <form onSubmit={execute} className="api-console-form">
      <fieldset disabled={busy} onChange={()=>{setConfirmed(false);setReply(undefined)}}>
        {endpoint.body?<label>JSON 请求体<textarea spellCheck={false} rows={Math.max(4,Math.min(body.split('\n').length+1,13))}
          value={body} onChange={e=>setBody(e.target.value)}/></label>:
          <div className="api-console-fields">{endpoint.requestFields.map(field=>field.name==='file'||field.name==='files'?
            <label key="file">{field.name} *<input type="file" required multiple={batch} onChange={e=>setFiles(Array.from(e.target.files??[]))}/></label>:
            <label key={field.name} title={field.description}>{field.name}{field.required?' *':''}
              <input type={field.type==='整数'?'number':'text'} required={field.required}
                value={fields[field.name]??''} onChange={e=>setFields({...fields,[field.name]:e.target.value})}/>
            </label>)}
            {endpoint.form && !batch && <label>Idempotency-Key（选填）<input pattern="[A-Za-z0-9_.:\-]{1,128}" maxLength={128}
              value={key} onChange={e=>setKey(e.target.value)} placeholder="重试时复用相同键"/></label>}
          </div>}
      </fieldset>
      {writing && <label className="api-confirm"><input type="checkbox" required disabled={busy} checked={confirmed}
        onChange={e=>setConfirmed(e.target.checked)}/>确认执行“{endpoint.title}”，操作会修改实际数据。</label>}
      <div className="api-console-path">
        <button className="api-docs-button api-docs-button--primary" disabled={busy}><Play size={14}/>{busy?'请求中…':'发送请求'}</button>
        {busy?<button className="api-docs-button" type="button" onClick={()=>current.current?.abort()}>停止等待</button>:
          <button className="api-docs-button" type="button" onClick={reset}><RotateCcw size={14}/>重置参数</button>}
        {reply && <span className={reply.ok?'api-console-ok':'api-console-error'} role="status">HTTP {reply.status} · {reply.duration} ms {reply.requestId && <code>{reply.requestId}</code>}</span>}
      </div>
      {error && <p role="alert" className="api-console-error">{error}</p>}
      {reply && <Code value={reply.text} language="实际响应" label="调试响应"/>}
    </form>
    <div className="api-console-path"><h4>生成调用代码</h4>
      {codes.map(code=><button key={code} type="button" className="api-docs-button" aria-pressed={language===code} onClick={()=>setLanguage(code)}>{code}</button>)}
    </div>
    <Code value={example(sample,language)} language={language==='Python'?'Python · requests':language==='Node.js'?'Node.js 22+ · ESM':'cURL · Bash'} label="调试代码"/>
  </>
}
