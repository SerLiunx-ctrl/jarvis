import { useEffect, useState } from 'react'
import { request, type PageResult } from '../api'
import { useCan } from '../access'

export type ProcessingRules = {
  sensitiveMode: 'WARN'|'MASK'|'BLOCK'|'REVIEW'
  normalizeSpace: boolean
  removePatterns: string[]
  fields: string[]
  removeMargins: boolean
  pdfColumns: 'NORMAL'|'AUTO'|'TWO'
  headerRows: number
  joinColumn: string
  slideNotes: boolean
  chunkSizeCharacters: number
  chunkOverlapCharacters: number
}
export type Template = { templateId:string; name:string; rules:ProcessingRules }
function defaults(chunkSizeCharacters:number, chunkOverlapCharacters:number):ProcessingRules {
  return { sensitiveMode:'WARN', normalizeSpace:false, removePatterns:[], fields:[], removeMargins:false,
    pdfColumns:'NORMAL', headerRows:0, joinColumn:'', slideNotes:true, chunkSizeCharacters, chunkOverlapCharacters }
}
const builtins: Template[] = [
  {templateId:'technical',name:'技术文档',rules:defaults(900,150)},
  {templateId:'policy',name:'企业制度',rules:{...defaults(600,100),normalizeSpace:true,removeMargins:true}},
  {templateId:'finance',name:'财务报表',rules:{...defaults(1200,0),headerRows:1,removeMargins:true}},
  {templateId:'product',name:'产品手册',rules:{...defaults(800,100),pdfColumns:'AUTO',removeMargins:true}},
  {templateId:'note',name:'个人笔记',rules:defaults(400,60)},
  {templateId:'general',name:'通用知识库',rules:defaults(1200,180)},
]

export function ProcessingTemplates({token,onChange,version=0,creating=false,allowDelete=false,onDelete}:{
  token:string; onChange:(rules?:ProcessingRules)=>void;version?:number;creating?:boolean;allowDelete?:boolean;onDelete?:()=>void
}){
  const can=useCan()
  const [page,setPage]=useState(1)
  const [data,setData]=useState<PageResult<Template>>()
  const [chosen,setChosen]=useState('')
  const [error,setError]=useState('')
  const enabled=can('kb:processing')
  useEffect(()=>{
    if(!enabled)return
    let valid=true
    setError('')
    request<PageResult<Template>>('/processing/templates',{token,query:{page,size:50}})
      .then(value=>{if(valid)setData(value)}).catch(error=>{if(valid)setError(error.message)})
    return ()=>{valid=false}
  },[enabled,page,token,version])
  useEffect(()=>setChosen(''),[version])
  async function remove(){
    if(!window.confirm('确定删除这个个人模板？已应用模板的库会保留现有配置。'))return
    try{
      await request('/processing/templates',{token,method:'DELETE',query:{templateId:chosen}})
      setChosen('');setPage(1);onDelete?.()
    }catch(e){setError(e instanceof Error?e.message:'删除失败')}
  }
  const options=(items:Template[])=>items.map(({name,templateId,rules})=>
    <option key={templateId} value={templateId} disabled={enabled&&rules.sensitiveMode==='REVIEW'&&!can('kb:review')}>
      {name} · {rules.chunkSizeCharacters} 字符，重叠 {rules.chunkOverlapCharacters} {rules.sensitiveMode==='REVIEW'?' · 先审后发':''}
    </option>)
  return <label>解析模板
    <select value={chosen} onChange={event=>{
      const key=event.target.value
      const value=[...builtins,...(data?.records??[])].find(t=>t.templateId===key)
      setChosen(key)
      onChange(value?.rules)
    }}>
      <option value="">{creating?'默认 · 使用服务端配置':'选择模板填充下方设置'}</option>
      <optgroup label="内置模板">{options(builtins)}</optgroup>
      {!!data?.records.length&&<optgroup label="我的模板">{options(data.records)}</optgroup>}
    </select>
    {allowDelete&&data?.records.some(t=>t.templateId===chosen)&&<button className="button secondary" type="button" onClick={()=>void remove()}>删除所选模板</button>}
    {data&&data.total>data.size&&<span className="ws-row">
      <button className="button secondary" type="button" disabled={page===1} onClick={()=>setPage(page-1)}>上一页</button>
      <small>模板第 {page} 页</small>
      <button className="button secondary" type="button" disabled={page*data.size>=data.total} onClick={()=>setPage(page+1)}>下一页</button>
    </span>}
    {error&&<small role="alert">模板操作失败，{error}</small>}
    {creating&&!enabled&&<small>当前账号仅应用模板中的切片长度与重叠设置。</small>}
  </label>
}
