import { useState } from 'react'
import { ArrowLeft, Plus, UserPlus } from 'lucide-react'
import { useAccount, usePage } from '../access'
import { date, PageTable } from './AccountPanels'
import { base, Confirm, Filter, form, Panel, useAction, useOptions, Window, type Team, type Unit } from './CollabUI'

interface Member { username:string; accountId:string; groups:string|null; department:string|null; joinedAt:string }
export const unitLabel = (unit:Unit) => (unit.kind==='DEPARTMENT'?'部门':'用户组')+' · '+unit.name

export function TeamDirectory({token}:{token:string}) {
  const teams=usePage<Team>(token,base+'teams')
  const [active,setActive]=useState<Team>()
  const [renaming,setRenaming]=useState<Team>()
  const action=useAction(token)
  if(active) return <TeamDetail token={token} team={active} back={()=>{setActive(undefined);teams.refresh()}}/>
  return <Panel title="组织与成员" hint="用部门和用户组为一批成员授权。每个账号在组织内只能归属一个部门，可以加入多个用户组。">
    <form className="co-row" onSubmit={e=>{
      const el=e.currentTarget
      action.send('POST','teams',form(e),()=>{el.reset();teams.search({})},'组织已创建')
    }}>
      <input required name="name" maxLength={80} placeholder="输入新组织名称" aria-label="组织名称"/>
      <button className="button primary" disabled={action.busy}><Plus size={16}/>创建组织</button>
      {!renaming && action.feedback}
    </form>
    <Filter placeholder="搜索组织" search={teams.search}/>
    <PageTable resource={teams} headings={['组织名称','创建人','成员数','操作']}>{team=>
      <tr key={team.id}><td><button className="text-button" onClick={()=>setActive(team)}>{team.name}</button></td>
        <td>{team.owner}</td><td>{team.members}</td>
        <td><div className="co-row"><button className="text-button" onClick={()=>setActive(team)}>查看成员</button>
          {team.managed && <><button className="text-button" onClick={()=>setRenaming(team)}>重命名</button>
            <Confirm title="解散" detail={'解散“'+team.name+'”将同时删除分组和对应的知识库授权。'} disabled={action.busy}
              onConfirm={()=>action.send('DELETE','teams',{teamId:team.id},teams.refresh,'已解散组织')}/></>}</div></td>
      </tr>}</PageTable>
    {renaming && <Window title="重命名组织" close={()=>setRenaming(undefined)}><form className="co-row" onSubmit={e=>
      action.send('PUT','teams',{...form(e),teamId:renaming.id},()=>{setRenaming(undefined);teams.refresh()})}>
      <input required name="name" aria-label="组织名称" maxLength={80} defaultValue={renaming.name}/>
      <button className="button primary" disabled={action.busy}>保存</button>{action.feedback}</form></Window>}
  </Panel>
}

function TeamDetail({token,team,back}:{token:string;team:Team;back:()=>void}) {
  const {accountId}=useAccount()
  const teamId=team.id
  const [revision,setRevision]=useState(0)
  const [scope,setScope]=useState('')
  const [renaming,setRenaming]=useState<Unit>()
  const [name,setName]=useState('')
  const units=usePage<Unit>(token,base+'units',{teamId})
  const options=useOptions<Unit>(token,'units',{teamId},revision)
  const members=usePage<Member>(token,base+'members',{teamId,unitId:scope||undefined})
  const groups=useAction(token)
  const people=useAction(token)
  const refresh=()=>{setRevision(v=>v+1);units.refresh();members.refresh()}
  const choices=options.rows.map(u=><option key={u.id} value={u.id}>{unitLabel(u)}</option>)
  return <div className="co-stack">
    <button className="text-button" onClick={back}><ArrowLeft size={16}/>返回组织列表</button>
    <Panel title={team.name+' · 成员'} hint={team.managed?'输入准确的注册用户名添加成员。再次选择部门会调整归属，不会移除用户组。':undefined}>
      {team.managed && <form className="co-row" onSubmit={e=>{
        const el=e.currentTarget
        const {username,unitId}=form(e)
        people.send('POST','members',{username,teamId,unitId:unitId||undefined},()=>{el.reset();refresh()},'成员已更新')
      }}>
        <input required name="username" placeholder="完整用户名" aria-label="完整用户名"/>
        <select name="unitId" aria-label="加入分组"><option value="">仅加入组织</option>{choices}</select>
        <button className="button primary" disabled={people.busy}><UserPlus size={16}/>添加或调整成员</button>
      </form>}
      {people.feedback}{options.error && <p className="co-error">{options.error}</p>}
      <form className="co-row co-filter" onSubmit={e=>{e.preventDefault();members.search({name})}}>
        <input type="search" placeholder="搜索成员" aria-label="搜索成员" value={name} onChange={e=>setName(e.target.value)}/>
        <select aria-label="按分组筛选成员" value={scope} onChange={e=>{setScope(e.target.value);members.search({name})}}>
          <option value="">全部成员</option>{choices}</select>
        <button className="button secondary">搜索</button>
      </form>
      <PageTable resource={members} headings={['成员','部门','用户组','加入时间','操作']}>{r=>{
        const self=r.accountId===accountId
        const removable=(team.managed||self)&&(!!scope||r.username!==team.owner)
        return <tr key={r.accountId}><td>{r.username}</td><td>{r.department||'—'}</td><td>{r.groups||'—'}</td>
          <td>{date(r.joinedAt)}</td><td>{removable?<Confirm title={scope?'移出分组':self?'退出组织':'移出组织'} disabled={people.busy}
            detail={r.username+' 将失去通过该'+(scope?'分组':'组织')+'获得的授权。'}
            onConfirm={()=>people.send('DELETE','members',{accountId:r.accountId,teamId,unitId:scope||undefined},self&&!scope?back:refresh,'成员已移除')}/>: '—'}</td></tr>
      }}</PageTable>
    </Panel>
    <Panel title="部门与用户组">
      {team.managed && <form className="co-row" onSubmit={e=>{
        const el=e.currentTarget
        groups.send('POST','units',{...form(e),teamId},()=>{el.reset();refresh()},'分组已创建')
      }}>
        <select name="kind" aria-label="分组类型"><option value="DEPARTMENT">部门</option><option value="GROUP">用户组</option></select>
        <input required name="name" maxLength={80} aria-label="分组名称" placeholder="分组名称"/>
        <button className="button secondary" disabled={groups.busy}><Plus size={16}/>新增</button>
        {!renaming && groups.feedback}
      </form>}
      <PageTable resource={units} headings={['分组','成员数','操作']}>{r=>
        <tr key={r.id}><td>{unitLabel(r)}</td><td>{r.members}</td><td>{team.managed?<div className="co-row">
          <button className="text-button" onClick={()=>setRenaming(r)}>重命名</button>
          <Confirm title="删除分组" detail={'删除“'+r.name+'”及其知识库授权，成员仍留在组织内。'} disabled={groups.busy}
            onConfirm={()=>groups.send('DELETE','units',{teamId,unitId:r.id},()=>{if(scope===r.id)setScope('');refresh()},'分组已删除')}/>
        </div>:'—'}</td></tr>}</PageTable>
      {renaming && <Window title="重命名分组" close={()=>setRenaming(undefined)}><form className="co-row" onSubmit={e=>
        groups.send('PUT','units',{...form(e),teamId,unitId:renaming.id},()=>{setRenaming(undefined);refresh()})}>
        <input name="name" required aria-label="分组名称" maxLength={80} defaultValue={renaming.name}/>
        <button className="button primary" disabled={groups.busy}>保存</button>{groups.feedback}</form></Window>}
    </Panel>
  </div>
}
