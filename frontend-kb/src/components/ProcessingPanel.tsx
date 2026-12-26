import { useEffect, useState } from 'react'
import { Archive, ChevronRight, FileCheck2, RefreshCw, Save, ScanText, ShieldCheck, SlidersHorizontal } from 'lucide-react'
import { request, type PageResult } from '../api'
import { useCan } from '../access'
import { ProcessingTemplates, type ProcessingRules, type Template } from './ProcessingTemplates'
import { InsightPager } from './InsightPager'
import { Modal } from './Dialogs'
import './ProcessingPanel.css'

type Current={ knowledgeBaseId:string; revision:string; rules:ProcessingRules }
type Report={ documentId:string;fileName:string;version:number;status:string;corrected:boolean;findings:Record<string,number>|null }
type Draft=Pick<Report,'documentId'|'version'|'findings'>&{ knowledgeBaseId:string; revision:string; content:string }
type Imported={path:string; documentId:string|null; error:string|null}
type Props={token:string;knowledgeBaseId:string;onChanged?:()=>void}
const api='/processing'
const modes={ WARN:'仅提示', MASK:'自动脱敏', BLOCK:'阻止发布', REVIEW:'先审核再索引' }
const descriptions={
  WARN:'记录敏感类型及出现次数，保留正文原值。',
  MASK:'切片和向量输入使用掩码。限制原表查询，原件由有下载权限的所有者保管。',
  BLOCK:'发现敏感信息直接停止索引，待修改后再提交。禁止直接查询原表。',
  REVIEW:'本库新文档及改动进入草稿，确认校正正文后请前往审核发布。审批通过前不生成新向量。',
}
const info=(error:unknown)=>error instanceof Error?error.message:'操作失败，请稍后重试'
function findings(data:Report['findings']) {
  return data===null?'未检测':Object.entries(data).map(([type,total])=>type+' '+total).join(' · ')||'未发现'
}

export function ProcessingPanel(props:Props) {
  return <Processor key={props.knowledgeBaseId} {...props}/>
}
function Processor({token,knowledgeBaseId,onChanged}:Props) {
  const can=useCan()
  const [current,setCurrent]=useState<Current>()
  const [changed,setChanged]=useState(false)
  const [version,setVersion]=useState(0)
  const [refresh,setRefresh]=useState(0)
  const [message,setMessage]=useState('')
  const [warn,setWarn]=useState('')
  const [working,setWorking]=useState(false)
  const [name,setName]=useState('')
  const rules=current?.rules
  const [screen,setScreen]=useState<'settings'|'reports'|'zip'>('settings')
  useEffect(()=>{
    let valid=true
    setWarn('')
    request<Current>(api,{token,query:{knowledgeBaseId}}).then(r=>{
      if(valid){setCurrent(r);setChanged(false)}
    }).catch(e=>{if(valid)setWarn(info(e))})
    return ()=>{valid=false}
  },[token,knowledgeBaseId,refresh])
  function update(change: Partial<ProcessingRules>){
    setMessage('');setWarn('');setChanged(true)
    setCurrent(c=>c&&({...c,rules:{...c.rules,...change}}))
  }
  function normalized() {
    return rules&&{...rules,fields:rules.fields.map(f=>f.trim()).filter(Boolean),removePatterns:rules.removePatterns.filter(Boolean)}
  }
  async function save(asTemplate=false){
    if(!current||!rules)return
    if(!asTemplate&&rules.sensitiveMode!=='WARN'&&!window.confirm('修改保护规则将清除旧索引并重新排队或转为待审核草稿，原件保留。确定保存？'))return
    setWorking(true);setWarn('');setMessage('')
    try{
      if(asTemplate){
        await request<Template>(api+'/templates',{token,method:'POST',json:{name,rules:normalized()}})
        setVersion(v=>v+1);setName('');setMessage('已保存模板，新建知识库时可选用。')
      } else{
        const applied=await request<Current>(api,{token,method:'PUT',json:{...current,rules:normalized()}})
        setCurrent(applied);setChanged(false);setMessage('设置已保存。文档已有的切片长度与重叠保持原值。')
        onChanged?.()
      }
    } catch(e){setWarn(info(e))}finally{setWorking(false)}
  }

  return <section className="process-view flow">
    <div className="process-bar">
      <div className="process-switch" role="group" aria-label="解析控制">
        <button aria-pressed={screen==='settings'} onClick={()=>setScreen('settings')}><SlidersHorizontal size={15}/>解析规则</button>
        {can('document:read')&&<button aria-pressed={screen==='reports'} onClick={()=>setScreen('reports')}><FileCheck2 size={15}/>检查与校正</button>}
        {['document:archive-upload','document:upload','document:update'].every(p=>can(p))&&
          <button aria-pressed={screen==='zip'} onClick={()=>setScreen('zip')}><Archive size={15}/>导入 ZIP</button>}
      </div>
      {screen==='settings'&&<div className="ws-row">
        <button type="button" disabled={working} className="icon-button" title="重新读取设置" onClick={()=>{
          if(!changed||window.confirm('放弃未保存的修改？'))setRefresh(v=>v+1)
        }}><RefreshCw size={15}/></button>
        {can('kb:update')&&<button type="button" disabled={working||!changed} className="button primary" onClick={()=>void save()}><Save size={15}/>保存规则</button>}
      </div>}
    </div>
    {message&&<p role="status">{message}</p>}{warn&&<p role="alert">{warn}</p>}
    {screen==='settings'&&rules&&<>
      <div className="process-track">
        {['原始文件','结构解析','正文清洗','敏感检查','切片','向量化','索引发布'].map((label,i)=>
          <span key={label}>{i>0&&<ChevronRight size={12}/>}{label}</span>)}
      </div>
      <fieldset disabled={working} className="process-editor">
        <div className="process-card">
          <h3>模板与切片</h3>
          <ProcessingTemplates token={token} version={version} onChange={r=>{if(r)update(r)}} allowDelete onDelete={()=>setVersion(v=>v+1)}/>
          <div className="process-pair">
            <label>切片长度<input type="number" min={1} max={100000} value={rules.chunkSizeCharacters} onChange={e=>update({chunkSizeCharacters:Number(e.target.value)})}/></label>
            <label>重叠长度<input type="number" min={0} max={rules.chunkSizeCharacters-1} value={rules.chunkOverlapCharacters} onChange={e=>update({chunkOverlapCharacters:Number(e.target.value)})}/></label>
          </div>
          <small>长度以字符计，仅新文档继承默认值。已有文档可通过整库重建重设。</small>
          <label>模板名称<input maxLength={80} placeholder="例如 产品规格书" value={name} onChange={e=>setName(e.target.value)}/></label>
          <button className="button secondary" disabled={!name.trim()} onClick={()=>void save(true)}>另存为个人模板</button>
        </div>
        <div className="process-card">
          <h3><ScanText size={16}/>结构解析</h3>
          <div className="process-pair">
            <label>PDF 版面<select value={rules.pdfColumns} onChange={e=>update({pdfColumns:e.target.value as ProcessingRules['pdfColumns']})}>
              <option value="NORMAL">默认阅读顺序</option><option value="AUTO">自动识别双栏</option><option value="TWO">强制左右双栏</option>
            </select></label>
            <label>Excel 表头行数<select value={rules.headerRows} onChange={e=>update({headerRows:Number(e.target.value)})}>
              {Array.from({length:9},(_,n)=><option key={n} value={n}>{n?n+' 行':'自动检测'}</option>)}
            </select></label>
          </div>
          <label>Excel 跨表关联列<input value={rules.joinColumn} maxLength={120} placeholder="例如 产品编号，留空关闭" onChange={e=>update({joinColumn:e.target.value})}/></label>
          <label>CSV、JSON、XML 使用的字段<input value={rules.fields.join(',')} placeholder="多个字段用逗号分隔，留空读取全部" onChange={e=>update({fields:e.target.value.split(/[,，]/)})}/></label>
          <label><input type="checkbox" checked={rules.removeMargins} onChange={e=>update({removeMargins:e.target.checked})}/>过滤 PDF 重复页眉和页脚</label>
          <label><input type="checkbox" checked={rules.slideNotes} onChange={e=>update({slideNotes:e.target.checked})}/>读取演示文稿备注</label>
        </div>
        <div className="process-card">
          <h3>正文清洗</h3>
          <label><input type="checkbox" checked={rules.normalizeSpace} onChange={e=>update({normalizeSpace:e.target.checked})}/>合并多余的空格和制表符</label>
          <label>删除匹配文字<textarea rows={4} placeholder="每行一条正则表达式，例如 ^内部资料.*$" value={rules.removePatterns.join('\n')} onChange={e=>update({removePatterns:e.target.value.split('\n')})}/></label>
          <small>最多 8 条规则，每条最多 120 个字符。不支持分组、分支和反向引用。仅提示模式下保存后，已有文档需重建索引才能应用规则。</small>
        </div>
        <div className="process-card">
          <h3><ShieldCheck size={16}/>敏感信息</h3>
          <label>处理方式<select value={rules.sensitiveMode} onChange={e=>update({sensitiveMode:e.target.value as ProcessingRules['sensitiveMode']})}>
            {Object.entries(modes).map(([mode,label])=><option disabled={mode==='REVIEW'&&!can('kb:review')} value={mode} key={mode}>{label}</option>)}
          </select></label>
          <p>{descriptions[rules.sensitiveMode]}</p>
          <small>按规则检测身份证号、银行卡号、手机号、邮箱及常见密钥。检测结果可能漏报或误报，应复核原件。限制型策略下的图片仅使用本地 OCR。</small>
        </div>
      </fieldset>
    </>}
    {screen==='zip'&&<ZipImport token={token} knowledgeBaseId={knowledgeBaseId} onChanged={onChanged}/>}
    {screen==='reports'&&<CheckReports token={token} knowledgeBaseId={knowledgeBaseId} onChanged={onChanged}/>}
  </section>
}

function CheckReports({token,knowledgeBaseId,onChanged}:Props){
  const can=useCan()
  const [data,setData]=useState<PageResult<Report>>()
  const [draft,setDraft]=useState<Draft>()
  const [selected,setSelected]=useState<Report>()
  const [error,setError]=useState('')
  const [busy,setBusy]=useState(false)
  const [name,setName]=useState('')
  const [detected,setDetected]=useState('')
  const [query,setQuery]=useState({name:'',detected:'',page:1})
  useEffect(()=>{
    let valid=true
    setBusy(true);setError('')
    request<PageResult<Report>>(api+'/reports',{token,query:{...query,knowledgeBaseId,detected:query.detected||undefined,size:20}})
      .then(value=>{if(valid)setData(value)}).catch(e=>{if(valid)setError(info(e))}).finally(()=>{if(valid)setBusy(false)})
    return ()=>{valid=false}
  },[token,knowledgeBaseId,query])
  async function open(doc:Report){
    setBusy(true);setError('')
    try{
      const result=await request<Draft>(api+'/draft',{token,query:{knowledgeBaseId,documentId:doc.documentId}})
      setDraft(result);setSelected(doc)
    }catch(e){setError(info(e))}finally{setBusy(false)}
  }
  async function save(reset:boolean){
    if(!draft||!window.confirm(reset?'恢复原件自动解析并提交索引？':'修改只影响本库的索引，原件不会更改。确定提交？'))return
    setBusy(true);setError('')
    try{
      await request(api+'/draft',{token,method:'PUT',json:{...draft,content:reset?null:draft.content}})
      setDraft(undefined);setQuery(q=>({...q}));onChanged?.()
    } catch(e){setError(info(e))}finally{setBusy(false)}
  }
  return <div className="process-card">
    <form className="ws-row" onSubmit={e=>{e.preventDefault();setQuery({name,detected,page:1})}}>
      <input type="search" aria-label="按文件名搜索" placeholder="按文件名搜索" value={name} onChange={e=>setName(e.target.value)}/>
      <select aria-label="敏感检查结果" value={detected} onChange={e=>setDetected(e.target.value)}>
        <option value="">全部文档</option><option value="true">有敏感项</option><option value="false">未发现敏感项</option>
      </select>
      <button className="button secondary" disabled={busy}>搜索</button>
      <button type="button" className="icon-button" title="刷新检查结果" disabled={busy} onClick={()=>setQuery(q=>({...q}))}><RefreshCw size={15}/></button>
    </form>
    <small>检查结果取自最近一次文档索引，仅统计类别与数量。同一敏感项出现在标题和正文时会重复计数。</small>
    {!draft&&error&&<p role="alert">{error}</p>}
    {data?.records.map(doc=><div className="process-row" key={doc.documentId}>
      <div><strong>{doc.fileName}</strong><small>版本 {doc.version}{doc.corrected?' · 已校正':''}</small></div>
      <span>{findings(doc.findings)}</span>
      {['document:correct','document:download'].every(p=>can(p))&&<button className="button secondary" disabled={busy} onClick={()=>void open(doc)}>检查正文</button>}
    </div>)}
    {data?.total===0&&<p>没有符合条件的文档。</p>}
    {data&&<InsightPager data={data} busy={busy} onPage={page=>setQuery(q=>({...q,page}))}/>}
    {selected&&draft&&<Modal title="校正解析正文" wide onClose={()=>{if(!busy){setDraft(undefined);setError('')}}}>
      <h2>校正解析正文</h2>
      <p>{selected.fileName} · 版本 {draft.version}</p><p>打开时检测结果 · {findings(draft.findings)}</p>
      <div className="process-view flow">
        <label>本库校正正文<textarea rows={15} maxLength={1000000} value={draft.content} onChange={e=>setDraft({...draft,content:e.target.value})}/></label>
        <small>可能包含未脱敏原文。保存后按 Markdown 重新切片，原有页码、单元格定位及直接查表会停用。原件替换后校正自动失效。</small>
        {error&&<p role="alert">{error}</p>}
        {can('document:update')&&can('kb:rebuild')&&<div className="ws-row">
          <button className="button primary" disabled={busy||!draft.content.trim()} onClick={()=>void save(false)}>提交校正</button>
          {selected.corrected&&<button className="button secondary" disabled={busy} onClick={()=>void save(true)}>恢复自动解析</button>}
        </div>}
      </div>
    </Modal>}
  </div>
}

function ZipImport({token,knowledgeBaseId,onChanged}:Props) {
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [items,setItems]=useState<Imported[]>()
  const [file,setFile]=useState<File>()
  async function run(){
    if(!file)return
    if(file.size>64*1024*1024){setError('压缩包不能超过 64 MiB');return}
    const form=new FormData()
    form.append('knowledgeBaseId',knowledgeBaseId);form.append('file',file)
    setBusy(true);setError('');setItems(undefined)
    try{
      setItems(await request<Imported[]>(api+'/archive',{token,form,method:'POST'}))
      setFile(undefined);onChanged?.()
    }catch(e){setError(info(e))}finally{setBusy(false)}
  }
  return <div className="process-card">
    <h3>导入 ZIP</h3>
    <p>保留相对目录，文件分别入库并生成索引。支持最多 100 个文件，压缩前后均不超过 64 MiB。请使用 UTF-8 文件名，不支持嵌套压缩包或加密文件。</p>
    <div className="ws-row"><input type="file" accept=".zip" aria-label="选择 ZIP 文件" disabled={busy}
      onChange={e=>{setFile(e.target.files?.[0]);setItems(undefined);setError('')}}/>
      <button className="button primary" disabled={busy||!file} onClick={()=>void run()}>{busy?'导入中…':'开始导入'}</button></div>
    {error&&<p role="alert">{error}</p>}
    {items&&<><h3>已导入 {items.filter(i=>i.documentId).length} / {items.length}</h3>
      {items.map(item=><div key={item.path} className="process-row"><span>{item.path}</span><span>{item.error||'已导入'}</span></div>)}</>}
  </div>
}
