import { useState } from 'react'
import { Bell, BookOpen, Check, Copy, Globe2, Link2, LockKeyhole, Star } from 'lucide-react'
import { BrandLogo } from './BrandLogo'
import { request, type PageResult } from '../api'
import { useCan, usePage } from '../access'
import { date, Feedback, PageTable } from './AccountPanels'
import { base, Confirm, Filter, form, levels, Pager, Panel, TextPieces, useAction, visibilities, Window, type Excerpt, type Library } from './CollabUI'

interface ShareLink { id:string; createdAt:string; expiresAt:string; maxViews:number; views:number; protectedByPassword:boolean }
interface Card extends Library { favorite:boolean; subscribed:boolean; unread:boolean; requestStatus:string|null }
interface Reading extends PageResult<Excerpt> { name:string; ticket?:string; expiresAt?:string }

export function Publishing({token, library, refresh}:{token:string;library:Library;refresh:()=>void}) {
  const can=useCan()
  const {knowledgeBaseId}=library
  const links=usePage<ShareLink>(token,base+'links',{knowledgeBaseId})
  const action=useAction(token)
  const publish=useAction(token)
  const [visibility,setVisibility]=useState(library.visibility)
  const [url,setUrl]=useState('')
  const [copied,setCopied]=useState(false)
  const expires=new Date(Date.now()+7*86400000)
  const defaultDate=new Date(expires.getTime()-expires.getTimezoneOffset()*60000).toISOString().slice(0,16)
  return <div className="co-stack">
    {can('collaboration:publish') && <Panel title="知识广场" hint="仅所有者可发布。已设为受限的文档始终向访客隐藏。">
      <form className="co-stack" onSubmit={e=>{
        const fields=form(e)
        publish.send('PUT','publication',{...fields,knowledgeBaseId},refresh,'发布范围已更新')
      }}>
        <div className="co-scopes">{(Object.keys(visibilities) as Library['visibility'][]).map(scope=>
          <label key={scope} className={scope===visibility?'is-selected':''}>
            <input type="radio" name="visibility" value={scope} checked={scope===visibility} onChange={()=>setVisibility(scope)}/>
            <strong>{visibilities[scope]}</strong>
            <small>{scope==='PRIVATE'?'广场隐藏，已签发的分享链接仍有效。':scope==='LISTED'?'访客可看名称、简介，登录后可申请加入。':'任何人都可以阅读现在及以后未受限的切片。'}</small>
          </label>)}</div>
        <label>广场简介<textarea name="description" placeholder="介绍知识库内容与适用范围" maxLength={500} defaultValue={library.description}/></label>
        <div className="co-row"><button className="button primary" disabled={publish.busy}><Globe2 size={16}/>保存发布范围</button>
          <a href="/explore" target="_blank" rel="noopener noreferrer" className="text-button">打开广场</a>{publish.feedback}</div>
      </form>
    </Panel>}
    <Panel title="只读分享链接" hint="链接独立于广场设置。持有者可读取本库所有未受限的已发布切片，不能下载原件。">
      {can('collaboration:publish') && <form className="co-row co-fields" onSubmit={e=>{
        const el=e.currentTarget
        const {expiresAt,password,maxViews}=form(e)
        setUrl('')
        void action.run(()=>request<{key:string}>(base+'links',{method:'POST',token,
          json:{knowledgeBaseId,expiresAt:new Date(expiresAt).toISOString(),password,maxViews:Number(maxViews)}}),
          result=>{setUrl(location.origin+'/share#key='+result.key);setCopied(false);el.reset();links.refresh()},'分享链接已生成')
      }}>
        <label>失效时间<input type="datetime-local" name="expiresAt" required defaultValue={defaultDate}/></label>
        <label>最多访问次数<input type="number" name="maxViews" min={1} max={100000} required defaultValue="10"/></label>
        <label>口令（选填）<input type="password" name="password" minLength={6} maxLength={72} autoComplete="new-password" placeholder="至少 6 个字符"/></label>
        <button className="button primary" disabled={action.busy}><Link2 size={16}/>生成链接</button>
      </form>}
      {action.feedback}
      {url && <Window title="请立即复制链接" close={()=>setUrl('')}>
        <div className="co-stack"><p>密钥仅显示一次。设置口令后，请通过其他渠道告知收件人。</p>
          <input aria-label="只读分享链接" readOnly value={url} onFocus={e=>e.currentTarget.select()}/>
          <div className="co-row"><button className="button primary" onClick={()=>void navigator.clipboard?.writeText(url)
            .then(()=>setCopied(true)).catch(()=>setCopied(false))}>{copied?<Check size={16}/>:<Copy size={16}/>}{copied?'已复制':'复制链接'}</button>
            <button className="button secondary" onClick={()=>setUrl('')}>关闭</button></div>
          <small>浏览器不支持自动复制时，可选中上方链接手动复制。</small></div>
      </Window>}
      <PageTable resource={links} headings={['签发时间','访问次数','口令','失效时间','状态','操作']}>{row=>
        <tr key={row.id}><td>{date(row.createdAt)}</td><td>{row.views} / {row.maxViews}</td><td>{row.protectedByPassword?'已设置':'无'}</td>
          <td>{date(row.expiresAt)}</td><td>{Date.parse(row.expiresAt)<=Date.now()?'已失效':row.views>=row.maxViews?'已用尽':'可访问'}</td>
          <td><Confirm title="撤销" detail="链接和所有已签发的阅读凭据将立即失效。" disabled={action.busy}
            onConfirm={()=>action.send('DELETE','links',{linkId:row.id},links.refresh,'链接已撤销')}/></td></tr>}</PageTable>
    </Panel>
  </div>
}

function Reader({shareKey,knowledgeBaseId}:{shareKey?:string;knowledgeBaseId?:string}) {
  const [data,setData]=useState<Reading>()
  const [keyword,setKeyword]=useState('')
  const [ticket,setTicket]=useState<string>()
  const action=useAction()
  function read(page=1,name=keyword,password?:string) {
    const identity=ticket?{ticket}:shareKey?{key:shareKey,password}:{knowledgeBaseId}
    setKeyword(name)
    void action.run(()=>request<Reading>('/public/library-content',{method:'POST',json:{...identity,page,name,size:10}}),
      result=>{setData(result); if(result.ticket)setTicket(result.ticket)},'')
  }
  return <div className="co-stack">
    {!data?<form className="co-stack" onSubmit={e=>read(1,'',form(e).password)}>
      {shareKey && <><p>成功打开将使用一次访问额度，阅读期间翻页不重复扣减。</p>
        <label>分享口令<input name="password" type="password" placeholder="未设置口令可留空" maxLength={72}/></label></>}
      <button className="button primary" disabled={action.busy}><BookOpen size={16}/>{action.busy?'正在打开…':'开始阅读'}</button>
    </form>:<>
      <div className="co-head"><h2>{data.name}</h2>{data.expiresAt && <small>阅读有效至 {date(data.expiresAt)}</small>}</div>
      <Filter placeholder="搜索文件名或正文" search={fields=>read(1,fields.name)}/>
      <TextPieces records={data.records}/>
      <Pager data={data} go={page=>read(page)} busy={action.busy}/>
    </>}
    {action.feedback}
  </div>
}

function ApplyDialog({item,token,close,refresh}:{item:Card;token:string;close:()=>void;refresh:()=>void}) {
  const action=useAction(token)
  return <Window title={'申请协作 · '+item.name} close={close}><form className="co-stack" onSubmit={e=>{
    const fields=form(e)
    action.send('POST','requests',{knowledgeBaseId:item.knowledgeBaseId,requestedLevel:Number(fields.role),note:fields.note},()=>{close();refresh()})
  }}>
    <label>申请角色<select name="role">{item.accessLevel===0 && <option value="1">只读</option>}<option value="2">编辑</option></select></label>
    <label>申请理由<textarea name="note" required maxLength={300} placeholder="说明希望协作的内容"/></label>
    <div className="co-row"><button className="button primary" disabled={action.busy}>提交申请</button>{action.feedback}</div>
  </form></Window>
}

export function Catalog({token}:{token?:string}) {
  const cards=usePage<Card>(token??'',token?base+'catalog':'/public/libraries')
  const action=useAction(token)
  const [reading,setReading]=useState<Card>()
  const [applying,setApplying]=useState<Card>()
  function follow(item:Card,change:Record<string,boolean>) {
    action.send('PUT','follow',{knowledgeBaseId:item.knowledgeBaseId,...change},cards.refresh,'')
  }
  return <div className="co-stack">
    <Filter placeholder="搜索广场名称、简介" search={cards.search}>
      {token && <select name="filter" aria-label="筛选广场知识库"><option value="ALL">全部知识库</option>
        <option value="FAVORITE">我的收藏</option><option value="SUBSCRIBED">我的订阅</option><option value="UNREAD">订阅有更新</option></select>}
    </Filter>
    {action.feedback}<Feedback {...cards}/>
    {!cards.loading && !cards.error && cards.data && <>
      {!cards.data.records.length && <p className="iam-placeholder">暂无符合条件的知识库</p>}
      <div className="co-grid">{cards.data.records.map(item=>
        <article className="co-card" key={item.knowledgeBaseId}>
          <div className="co-head"><span className="iam-tag">{visibilities[item.visibility]}</span>
            {item.unread && <button className="text-button" onClick={()=>follow(item,{markRead:true})}>有更新 · 标为已读</button>}</div>
          <h2>{item.name}</h2><p>{item.description || '暂无简介'}</p>
          <small>更新于 {date(item.updatedAt)}</small>
          <footer className="co-row">
            {item.visibility==='PUBLIC' && <button className="button secondary" onClick={()=>setReading(item)}><BookOpen size={16}/>阅读</button>}
            {token ? <>
              {item.accessLevel>0 && <a className="text-button" href={'/workspace/collaboration?knowledgeBaseId='+item.knowledgeBaseId}>进入协作 · {levels[item.accessLevel]}</a>}
              {item.accessLevel<2 && <button className="text-button" disabled={item.requestStatus==='PENDING'} onClick={()=>setApplying(item)}>
                {item.requestStatus==='PENDING'?'待审批':item.accessLevel===1?'申请编辑':'申请加入'}</button>}
              <button className="text-button" disabled={action.busy} aria-pressed={item.favorite} onClick={()=>follow(item,{favorite:!item.favorite})}>
                <Star size={15} fill={item.favorite?'currentColor':'none'}/>{item.favorite?'已收藏':'收藏'}</button>
              <button className="text-button" disabled={action.busy} aria-pressed={item.subscribed} onClick={()=>follow(item,{subscribed:!item.subscribed})}>
                <Bell size={15}/>{item.subscribed?'已订阅':'订阅'}</button>
            </>:<a className="text-button" href="/login">登录后申请协作</a>}
          </footer>
        </article>)}</div>
      <Pager data={cards.data} go={cards.setPage}/>
    </>}
    {reading && <Window title={reading.name} close={()=>setReading(undefined)}><Reader knowledgeBaseId={reading.knowledgeBaseId}/></Window>}
    {applying && token && <ApplyDialog token={token} item={applying} close={()=>setApplying(undefined)} refresh={cards.refresh}/>}
  </div>
}

export function PublicLibraryPanel({token}:{token?:string}) {
  const sharing=location.pathname.replace(/\/+$/, '')==='/share'
  const key=new URLSearchParams(location.hash.slice(1)).get('key') || new URLSearchParams(location.search).get('key')
  const [guest,setGuest]=useState(false)
  return <div className="public-site">
    <header className="public-header"><div className="public-header-inner public-container">
      <a href="/" className="public-brand" aria-label="Jarvis 知识库首页"><BrandLogo /></a>
      <nav className="public-nav" aria-label="公共导航">
        <a href="/">首页</a><a href="/explore" aria-current={!sharing?'page':undefined}>知识广场</a><a href="/docs">接口文档</a>
      </nav>
      <div className="public-header-actions">
        <a href={token?'/workspace/collaboration':'/login'} className="button primary public-header-cta">{token?'共享与协作':'登录'}</a>
      </div>
    </div></header>
    <main className="iam co co-public public-container">
    <header className="page-heading"><div><h1>{sharing?'只读分享':'知识广场'}</h1>
      <p>{sharing?'按分享设置阅读已发布的文档内容。':'发现已发布的知识库，阅读公开文档或申请加入协作。'}</p></div>
      {sharing?<LockKeyhole size={30}/>:token?<button className="button secondary" onClick={()=>setGuest(!guest)}>
        <Globe2 size={16}/>{guest?'返回账号视图':'访客视图'}</button>:<Globe2 size={30}/>}</header>
    {sharing?<Panel title="打开分享">{key?<Reader key={key} shareKey={key}/>:<p className="co-error">缺少分享密钥，请使用完整链接。</p>}</Panel>
      :<Catalog key={token&&!guest?'account':'guest'} token={guest?undefined:token}/>}
    </main></div>
}
