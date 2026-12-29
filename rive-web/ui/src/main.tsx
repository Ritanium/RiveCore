import {useEffect, useState} from 'react'
import {createRoot} from 'react-dom/client'
import './style.css'

let code = location.hash.slice(1)
history.replaceState(null, '', '/')
let token = ''
let dirty = false
function expire() {
  token=''
  dirty=false
  window.dispatchEvent(new Event('session-ended'))
}
class ApiError extends Error {
  constructor(readonly status:number,message:string) {super(message)}
}
window.addEventListener('beforeunload', event => {
  if (dirty) { event.preventDefault(); event.returnValue = true }
})
async function api<T>(path: string, data?: unknown, key = token): Promise<T> {
  const response = await fetch('/api/' + path, {
    method: data === undefined ? 'GET' : 'POST',
    headers: { Authorization: 'Bearer ' + key, 'Content-Type':'application/json' },
    body: data === undefined ? undefined : JSON.stringify(data),
    credentials:'omit', cache:'no-store', redirect:'error'
  })
  if (!response.ok) {
    if (response.status === 401 && key && key === token) expire()
    throw new ApiError(response.status,({400:'Check the values and inheritance graph.',401:'Request a new link in Minecraft.',
      403:'This session cannot make that change.',404:'The record could not be found.',409:'The data changed or conflicts with another record. Refresh and review the change.'} as Record<number,string>)[response.status] ?? 'The service could not complete this request.')
  }
  const content=await response.text()
  return (content ? JSON.parse(content) : undefined) as T
}
const labels:Record<string,string> = {overview:'Overview',online:'Online players',players:'Player profiles',ranks:'Ranks',
  policy:'Permission editor',grants:'Grants',punishments:'Punishments',reports:'Reports',staff:'Staff activity',
  servers:'Servers',economy:'Economy',audit:'Audit log',settings:'Settings'}
const groups = [['Network','overview','online','players'],['Administration','ranks','policy','grants','punishments','reports','staff'],
                ['Operations','servers','economy','audit','settings']]
type Row = Record<string,string>
type Profile = {name:string,write:boolean,server:string,expires:number}
type Edit = {kind:string,owner:string,node:string,context:string,duration:string,action:string}
type Preview = {revision:number,rules:Array<{pattern:string,allow:boolean,context:Row,expiry:number}>,parents:Record<string,string[]>}
const format=(text:string)=>text.replaceAll('_',' ')
function Mark() {
  return <div className="brand"><svg viewBox="0 0 32 32" width="31" height="31" aria-hidden="true">
    <path fill="currentColor" d="M2 2h18l10 8-10 9H9v11H2V13h15l4-3-4-2H2zM13 22h9l8 8h-9z"/>
  </svg>RiveCore</div>
}
type Action = {id:string,label:string,value?:string,duration?:boolean,reason?:boolean}
const actions:Record<string,Action[]> = {
  ranks:[{id:'rank.create',label:'Create rank'},{id:'rank.rename',label:'Rename rank',value:'New name'},
    {id:'rank.setweight',label:'Set weight',value:'Weight'},{id:'rank.setprefix',label:'Set prefix',value:'Prefix'},
    {id:'rank.setdisplay',label:'Set display name',value:'Display name'},
    {id:'rank.sethidden',label:'Set hidden',value:'true or false'},
    {id:'rank.setstaff',label:'Set staff label',value:'true or false'},
    {id:'rank.setdonor',label:'Set donor label',value:'true or false'},
    {id:'rank.setmeta',label:'Set metadata',value:'Key and value separated by a space'},
    {id:'rank.unsetmeta',label:'Remove metadata',value:'Key'},
    {id:'rank.setsuffix',label:'Set suffix',value:'Suffix'},{id:'rank.setcolor',label:'Set color',value:'Color'},
    {id:'rank.delete',label:'Delete rank'}],
  grants:[{id:'grant.create',label:'Grant rank',value:'Rank',duration:true,reason:true},
    {id:'grant.revoke',label:'Revoke grant',value:'Grant UUID',reason:true}],
  punishments:[{id:'punish.ban',label:'Ban',duration:true,reason:true},{id:'punish.mute',label:'Mute',duration:true,reason:true},
    {id:'punish.restrict',label:'Restrict commands',duration:true,reason:true},{id:'punish.warn',label:'Warn',reason:true},
    {id:'punish.unban',label:'Remove active bans and IP bans',reason:true},
    {id:'punish.unmute',label:'Remove active mutes and shadow mutes',reason:true},
    {id:'punish.unrestrict',label:'Remove active command restrictions',reason:true}],
  reports:[{id:'report.claim',label:'Claim report'},{id:'report.assign',label:'Assign report',value:'Staff UUID'},
    {id:'report.resolve',label:'Resolve report',reason:true}]
}
function Manage({page,server,row,saved}:{page:string,server:string,row?:Row,saved:()=>void}) {
  const options=actions[page]
  const [action,choose]=useState(options[row && (page==='grants'||page==='ranks')?1:0])
  const [target,select]=useState(row?.player ?? row?.id ?? '')
  const [value,change]=useState(page==='grants'?row?.id??'':'')
  const [duration,term]=useState('1h')
  const [reason,describe]=useState('')
  const [busy,wait]=useState(false)
  const [error,warn]=useState('')
  const [result,success]=useState('')
  const label=page==='ranks'?'Rank name':page==='reports'?'Report UUID':'Player UUID'
  const scope=page==='ranks'||page==='reports'?'Network':server
  async function submit(){
    const details=[action.label,scope,target,action.value&&value,action.duration&&duration,action.reason&&reason].filter(Boolean)
    if (busy || !confirm('Confirm change\n\n'+details.join('\n')))return
    wait(true);warn('');success('')
    try {
      const data=await api<{result:string}>('manage',{operation:action.id,target,value:action.value?value:'',
        duration:action.duration?duration:'',reason:action.reason?reason:''})
      success(data.result);saved();describe('');change('');select('')
    }catch(e){warn((e as Error).message)}finally{wait(false)}
  }
  return <form className="form manage" onSubmit={e=>{e.preventDefault();void submit()}}>
    <h2>Manage {labels[page].toLowerCase()} · {scope}</h2>
    <fieldset className="fields" disabled={busy}><label>Action<select value={action.id}
      onChange={e=>{choose(options.find(item=>item.id===e.target.value)!);change('');success('');warn('')}}>
      {options.map(item=><option key={item.id} value={item.id}>{item.label}</option>)}</select></label>
      <label>{label}<input required maxLength={48} value={target} onChange={e=>select(e.target.value)}/></label>
      {action.value&&<label>{action.value}<input required maxLength={500} value={value} onChange={e=>change(e.target.value)}/></label>}
      {action.duration&&<label>Duration<input required placeholder="1h, 7d or permanent" value={duration} onChange={e=>term(e.target.value)}/></label>}
      {action.reason&&<label>{page==='reports'?'Resolution':'Reason'}<input required maxLength={500} value={reason} onChange={e=>describe(e.target.value)}/></label>}
      <button className="primary">{busy?'Saving…':'Review change'}</button></fieldset>
    {error&&<p role="alert">{error}</p>}{result&&<p className="ok" role="status">Saved · {result}</p>}
  </form>
}

function Table({page,open,me,recent=false}:{page:string,open:(kind:string,id:string)=>void,me?:Profile,recent?:boolean}) {
  const [selected,select]=useState<{row:Row,index:number}>()
  const manage=me?.write && actions[page]
  const [rows,setRows]=useState<Row[]>()
  const [q,search]=useState('')
  const [offset,move]=useState(0)
  const [error,warn]=useState('')
  const [version,refresh]=useState(0)
  useEffect(()=>{
    let active=true
    warn('');setRows(undefined)
    api<Row[]>('data/'+page+'?offset='+offset).then(r=>{if(active)setRows(r)}).catch(e=>{if(active)warn(e.message)})
    return ()=>{active=false}
  },[page,offset,version])
  const columns=Object.keys(rows?.[0]??{})
  const filtered=rows?.slice(0,recent?6:undefined).filter(r=>Object.values(r).some(v=>v.toLowerCase().includes(q.toLowerCase())))
  return <section className="surface">
    {manage&&<Manage key={selected?.index??0} page={page} server={me!.server} row={selected?.row} saved={()=>refresh(v=>v+1)}/>}
    {!recent&&<div className="toolbar"><input value={q} onChange={e=>search(e.target.value)} placeholder="Search this page" aria-label="Search this page"/>
    <button onClick={()=>refresh(version+1)}>Refresh</button></div>}
    {error ? <p role="alert">{error}</p> : !rows ? <p>Loading records…</p> : !filtered?.length ?
      <div className="empty">{q?'No matches on this page.':'No records to display.'}</div> :
      <div className="scroll"><table><thead><tr>{manage&&<th>Action</th>}{columns.map(k=><th key={k}>{format(k)}</th>)}</tr></thead>
      <tbody>{filtered.map((row,i)=><tr key={i}>{manage&&<td data-label="Action"><button className="link" onClick={()=>select(s=>({row,index:(s?.index??0)+1}))}>Select</button></td>}{columns.map(k=>{
        const v=row[k]??''
        const display=['created','recorded','started','ended','expires','ends','first_join','last_seen','heartbeat','resolved','revoked_at'].includes(k)
          ? Number(v)>9e15?'Permanent':Number(v)?new Date(Number(v)).toLocaleString():'—':v || '—'
        const link=page==='players'&&k==='username' || page==='ranks'&&k==='id'
        return <td key={k} data-label={format(k)}>{link?<button className="link" onClick={()=>open(page==='players'?'user':'rank',row.id)}>{display} ↗</button>:display}</td>
      })}</tr>)}</tbody></table></div>}
    {!recent&&<div className="toolbar"><small>Page {1+offset/50}</small><span className="spacer"/>
      <button disabled={!offset} onClick={()=>move(offset-50)}>Previous</button>
      <button disabled={rows?.length!==50} onClick={()=>move(offset+50)}>Next</button>
    </div>}</section>
}
function Overview({open,audit}:{open:(kind:string,id:string)=>void,audit:()=>void}) {
  const [data,set]=useState<Record<string,number>>()
  const [error,warn]=useState('')
  useEffect(()=>{api<Record<string,number>>('summary').then(set).catch(e=>warn(e.message))},[])
  return <>{error&&<p role="alert">{error}</p>}<div className="stats">
    {Object.entries({players:'Player profiles',ranks:'Ranks',reports:'Open reports',punishments:'Punishment records'}).map(([k,title])=>
      <div key={k}><span>{title}</span><strong>{data?.[k]?.toLocaleString()??'—'}</strong></div>)}
    </div><div className="section-title"><h2>Recent activity</h2><button className="link" onClick={audit}>View audit log ↗</button></div>
    <Table page="audit" open={open} recent/></>
}
function Policy({initial,write}:{initial:string[],write:boolean}) {
  const [kind,setKind]=useState(initial[0])
  const [owner,setOwner]=useState(initial[1])
  const [data,set]=useState<Preview>()
  const [query,search]=useState('')
  const [node,nodeChange]=useState('')
  const [action,choice]=useState('allow')
  const [context,scope]=useState('')
  const [duration,term]=useState('permanent')
  const [pending,stage]=useState<Edit[]>([])
  const [error,warn]=useState('')
  const [busy,wait]=useState(false)
  const [saved,success]=useState(false)
  const [parent,inherit]=useState(false)
  const [conflict,stale]=useState(false)
  const unsaved=pending.length>0
  useEffect(()=>{dirty=unsaved;return ()=>{dirty=false}},[unsaved])
  function addEdit(){
    if (busy || pending.length>=100) return
    const target=node.trim().toLowerCase()
    const parts=parent || !context.trim()?[]:context.toLowerCase().split(',').map(v=>v.trim()).sort()
    if (!target || parts.some(v=>!/^[-\w]{1,48}=[-\w]{1,48}$/.test(v)) ||
        new Set(parts.map(v=>v.split('=')[0])).size!==parts.length) {
      warn('Check the node and context. Use one key=value pair per context.')
      return
    }
    const item={kind:parent?'parent':kind,owner,node:target,context:parts.join(','),
      duration:parent||action==='remove'?'permanent':duration.trim(),action}
    if (pending.some(v=>v.kind===item.kind && v.node===item.node && v.context===item.context)) {
      warn('This change is already in the preview. Remove it before adding a replacement.')
      return
    }
    success(false);warn('');stage([...pending,item]);nodeChange('')
  }
  async function load(){
    wait(true);warn('')
    const subject=owner.trim().toLowerCase()
    try {
      const current=await api<Preview>('policy?'+new URLSearchParams({kind,owner:subject}))
      setOwner(subject);set(current);stale(false)
    }
    catch(e){warn((e as Error).message)}finally{wait(false)}
  }
  useEffect(()=>{if(owner)void load()},[])
  async function apply(){
    if (busy || conflict || !data || !pending.length) return
    wait(true);warn('')
    try {
      await api('policy',{revision:data.revision,edits:pending})
      stage([]);set(undefined);success(true);await load()
    } catch(e){
      if (e instanceof ApiError && e.status===409) stale(true)
      warn((e as Error).message)
    } finally{wait(false)}
  }
  const rows=data?.rules.filter(r=>r.pattern.toLowerCase().includes(query.toLowerCase()))
  return <><section className="surface form">
    <div className="toolbar"><select aria-label="Subject type" value={kind} disabled={unsaved||busy} onChange={e=>{setKind(e.target.value);set(undefined);setOwner('');inherit(false);success(false);warn('')}}>
      <option value="rank">Rank</option><option value="user">Player UUID</option></select>
      <input value={owner} disabled={unsaved||busy} maxLength={48} onChange={e=>{setOwner(e.target.value);set(undefined);success(false);warn('')}} aria-label="Subject"/>
      <button disabled={!owner.trim()||unsaved||busy} onClick={load}>Load policy</button></div>
    {error&&<p role="alert">{error}</p>}{saved&&<p role="status" className="ok">Changes committed.</p>}
    {conflict&&<button disabled={busy} onClick={load}>Review latest policy</button>}
    {data&&<><div className="toolbar"><small>Revision {data.revision}</small>
      <input aria-label="Search nodes" placeholder="Search nodes" value={query} onChange={e=>search(e.target.value)}/></div>
      {kind==='rank'&&<p>Parents · {data.parents[owner]?.join(', ')||'None'}</p>}
      {rows?.length?<div className="scroll"><table><thead><tr><th>Node</th><th>State</th><th>Context</th><th>Expires</th></tr></thead>
      <tbody>{rows.map((r,i)=><tr key={i}><td data-label="Node">{r.pattern}</td><td data-label="State" className={r.allow?'ok':'bad'}>{r.allow?'Allow':'Deny'}</td>
        <td data-label="Context">{Object.entries(r.context).map(a=>a.join('=')).join(', ')||'Any'}</td>
        <td data-label="Expires">{r.expiry>9e15?'Permanent':new Date(r.expiry).toLocaleString()}</td></tr>)}</tbody></table></div>:
        <p>No matching explicit nodes.</p>}
      {write?<form onSubmit={e=>{e.preventDefault();addEdit()}}>
        <h2>Stage a change</h2><div className="fields">
          {kind==='rank'&&<label>Type<select value={parent?'parent':'node'} onChange={e=>{inherit(e.target.value==='parent');choice('allow')}}>
            <option value="node">Permission</option><option value="parent">Inheritance</option></select></label>}
          <label>{parent?'Parent rank':'Node'}<input maxLength={parent?48:160} value={node} onChange={e=>nodeChange(e.target.value)} required/></label>
          <label>State<select value={action} onChange={e=>choice(e.target.value)}><option value="allow">{parent?'Add':'Allow'}</option>
            {!parent&&<option value="deny">Deny</option>}<option value="remove">Remove</option></select></label>
          {!parent&&<><label>Context<input maxLength={220} placeholder="server=hub,world=spawn" value={context} onChange={e=>scope(e.target.value)}/></label>
          {action!=='remove'&&<label>Duration<input maxLength={32} value={duration} onChange={e=>term(e.target.value)} required/></label>}</>}
          <button disabled={busy||pending.length>=100}>Add to preview</button></div></form>:<p>Read-only access</p>}
    </>}
    {unsaved&&<div className="preview"><h2>Unsaved changes</h2>
      {pending.map((v,i)=>{
        const prior=data?.rules.find(r=>r.pattern===v.node && Object.entries(r.context).map(pair=>pair.join('=')).sort().join(',')===v.context)
        const before=v.kind==='parent'?(data?.parents[v.owner]?.includes(v.node)?'Inherited':'Absent'):prior?(prior.allow?'Allow':'Deny'):'Unset'
        const after=v.action==='remove'?'Remove':v.kind==='parent'?'Inherit':v.action==='allow'?'Allow':'Deny'
        return <div className="change" key={i}><div><strong>{v.node}</strong> · {before} → {after}
          <small>{v.kind==='parent'?'Parent rank':(v.context||'Any context')+(v.action==='remove'?'':' · '+v.duration)}</small></div>
          <button type="button" aria-label={'Remove '+v.node+' from preview'} disabled={busy} onClick={()=>{
            stage(pending.filter((_,index)=>index!==i));if (pending.length===1) {warn('');stale(false)}
          }}>Remove</button></div>
      })}
      <div className="toolbar"><button disabled={busy} onClick={()=>{stage([]);warn('');stale(false)}}>Discard</button>
        <button className="primary" disabled={busy||conflict||!data} onClick={apply}>Apply all changes</button></div></div>}
  </section></>
}
function App(){
  const [me,identify]=useState<Profile>()
  const [page,go]=useState('overview')
  const [initial,select]=useState(['rank','default'])
  const [error,warn]=useState('')
  const [dark,toggle]=useState(matchMedia('(prefers-color-scheme:dark)').matches)
  const [checking,check]=useState(Boolean(code))
  useEffect(()=>{
    function end(){identify(undefined);check(false);warn('Your session ended. Request a new link in Minecraft.')}
    window.addEventListener('session-ended',end)
    if (code) {
      const exchange=api<{token:string}>('redeem',{},code)
      code=''
      exchange.then(async value=>{
        token=value.token
        const user=await api<Profile>('me')
        if (token===value.token) identify(user)
      }).catch(()=>{token='';warn('Unable to sign in. Request a new link in Minecraft.')}).finally(()=>check(false))
    }
    return ()=>window.removeEventListener('session-ended',end)
  },[])
  useEffect(()=>{
    if (!me) return
    const remaining=me.expires-Date.now()
    if (remaining<=0) {expire();return}
    const timer=setTimeout(expire,remaining)
    const checkTime=()=>{if (Date.now()>=me.expires) expire()}
    document.addEventListener('visibilitychange',checkTime)
    window.addEventListener('pageshow',checkTime)
    return ()=>{
      clearTimeout(timer)
      document.removeEventListener('visibilitychange',checkTime)
      window.removeEventListener('pageshow',checkTime)
    }
  },[me])
  function navigate(id:string) {
    if (page===id || (dirty && !confirm('Discard unsaved changes?'))) return
    dirty=false
    go(id)
  }
  async function signOut() {
    if (dirty && !confirm('Discard unsaved changes and sign out?')) return
    const key=token
    expire()
    warn('Signing out…')
    try {await api('logout',{},key);warn('Signed out. Open a new link from Minecraft to sign in.')}
    catch {warn('Signed out locally. The server could not confirm sign out. Request a new link to invalidate the old session.')}
  }
  function open(kind:string,id:string){select([kind,id]);go('policy')}
  if (!me) return <div className="center" data-dark={dark}><section className="login surface"><Mark/>
    <h1>Network administration</h1><p>{error|| (checking?'Checking your private link…':'Open a private link from Minecraft to sign in.')}</p>
    <code>/rivecore editor</code><p>Links expire after 60 seconds and work once.</p></section></div>
  return <div className="layout" data-dark={dark}><aside><Mark/><nav>{groups.map(([heading,...ids])=>
    <section key={heading}><h3>{heading}</h3>{ids.map(id=>
      <button key={id} aria-current={page===id?'page':undefined} onClick={()=>navigate(id)}>{labels[id]}</button>)}</section>)}</nav>
    <select className="mobile-nav" aria-label="Section" value={page} onChange={e=>navigate(e.target.value)}>
      {groups.map(([heading,...ids])=><optgroup label={heading} key={heading}>{ids.map(id=>
        <option value={id} key={id}>{labels[id]}</option>)}</optgroup>)}
    </select>
    <button className="logout" onClick={signOut}>Sign out</button></aside>
    <main><header><span className="status">{me.server}</span><span className="spacer"/><span>{me.name} · {me.write?'Editor':'Viewer'}</span>
    <button onClick={()=>toggle(!dark)}>{dark?'Light':'Dark'} mode</button></header>
    <h1>{labels[page]}</h1>
    {page==='overview'?<Overview open={open} audit={()=>navigate("audit")}/>:page==='policy'?<Policy initial={initial} write={me.write}/>:
    page==='settings'?<section className="surface form"><h2>Session</h2><p>{me.name} · {me.server}</p>
      <p>Expires at {new Date(me.expires).toLocaleTimeString()}</p><p>Server settings are managed in the RiveCore configuration files.</p></section>:
    <Table key={page} page={page} open={open} me={me}/>}</main></div>
}
createRoot(document.getElementById('root')!).render(<App/>)
