import {useState} from 'react'
import {LoaderCircle, Play} from 'lucide-react'
import {channels,cleanFilters,LibraryPicker,reason,StrategyFields} from './SearchControls'
import {searchApi,type SearchOutput,type SearchInput} from './searchApi'

const names:Record<string,string>={EXACT:'精确匹配',SYNONYM:'专业词典',HIDE:'屏蔽规则',BELOW:'最低分过滤',DUPLICATE:'去重过滤',LIMIT:'条数截断',REWRITE:'问题改写',FUSION:'融合',RERANK:'重排',CONTEXT:'上下文',...channels}
export function TraceChart({output}:{output:SearchOutput}){
  const trace=output.trace??[]
  const steps=[
    ...trace.filter(s=>s.channel==='REWRITE'),
    ...output.diagnostics.flatMap(d=>[
      ...(d.embeddingMs>0?[{channel:'问题向量',model:d.model,count:1,elapsedMs:d.embeddingMs,queries:[]}]:[]),
      {...d,queries:[]}
    ]),
    ...trace.filter(s=>s.channel!=='REWRITE')
  ]
  const peak=Math.max(...steps.map(s=>s.elapsedMs),0.01)
  if(!steps.length)return null
  return <section className="flow-trace" aria-label="检索阶段耗时">
    {steps.map((s,i)=><div key={i} className="flow-step" title={s.model+' · '+s.count+' 条'}>
      <span>{names[s.channel]??s.channel} · {s.count}</span>
      <i><b style={{width:Math.max(0.5,s.elapsedMs/peak*100)+'%'}}/></i>
      <span>{s.elapsedMs.toFixed(2)} ms</span>
      {!!s.queries?.length&&<small>{s.channel==='SYNONYM'?'别名扩展':'改写结果'}　{s.queries.join('　·　')}</small>}
    </div>)}
  </section>
}

export function CompareSearch({token,draft}:{token:string;draft:SearchInput}){
  const [open,setOpen]=useState(false)
  return <details className="ws-panel flow flow-compare" onToggle={e=>setOpen(e.currentTarget.open)}>
    <summary>A/B 检索对比</summary>
    {open&&<CompareForm token={token} draft={draft}/>}
  </details>
}
function CompareForm({token,draft}:{token:string;draft:SearchInput}){
  const [question,setQuestion]=useState(draft.question)
  const [plans,setPlans]=useState<SearchInput[]>([draft,{...draft,strategy:{...draft.strategy,mode:'KEYWORD'}}])
  const [results,setResults]=useState<PromiseSettledResult<SearchOutput>[]>([])
  const [pending,setPending]=useState(false)
  async function run(){
    if(pending)return
    setPending(true);setResults([])
    const data:PromiseSettledResult<SearchOutput>[]=[]
    // 串行执行，单并发配额也可对比。
    for(const plan of plans){
      try{
        const output=await searchApi.search(token,{...plan,question:question.trim(),filters:cleanFilters(draft.filters)})
        data.push({status:'fulfilled',value:output})
      }catch(e){data.push({status:'rejected',reason:e})}
    }
    setResults(data);setPending(false)
  }
  return <div className="sl-stack">
    <small>可选用不同向量模型的知识库，或在同一库比较检索策略。沿用下方文档筛选，依次计入两次检索。</small>
    <div className="ws-row"><input style={{flex:1}} aria-label="对比问题" placeholder="输入同一个检索问题" value={question} maxLength={1200}
      onChange={e=>{setQuestion(e.target.value);setResults([])}} disabled={pending}/>
      <button disabled={pending||!question.trim()||plans.some(p=>!p.knowledgeBaseIds.length)} className="button primary" onClick={()=>void run()}>
        {pending?<LoaderCircle size={14} className="spin"/>:<Play size={14}/>}开始对比</button></div>
    <div className="flow-cols">{plans.map((plan,i)=>{
      function update(changes:Partial<SearchInput>){setPlans(ps=>ps.map((p,n)=>n===i?{...p,...changes}:p));setResults([])}
      const result=results[i]
      const output=result?.status==='fulfilled'?result.value:undefined
      return <section key={i} className="sl-card">
        <h3>方案 {i?'B':'A'}</h3>
        <fieldset className="sl-stack" disabled={pending}>
          <LibraryPicker token={token} value={plan.knowledgeBaseIds} onChange={knowledgeBaseIds=>update({knowledgeBaseIds})}/>
          <StrategyFields value={plan.strategy} onChange={strategy=>update({strategy})}/>
        </fieldset>
        {result?.status==='rejected'&&<p role="alert">{reason(result.reason)}</p>}
        {output&&<>
          <strong>{output.records.length} 条命中 · {output.elapsedMs.toFixed(2)} ms {output.cache==='HIT'?'· 缓存命中（图为首次召回）':''}</strong>
          <TraceChart output={output}/>
          {output.records.map((r,j)=><article key={r.chunkId} className="flow-version"><strong>{j+1}. {r.fileName} · {r.score.toFixed(3)}</strong>
            <small>{r.headingPath}</small><div className="flow-text">{r.content}</div></article>)}
        </>}
      </section>
    })}</div>
  </div>
}
