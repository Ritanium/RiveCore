import {useEffect, useState} from 'react'
import {createRoot} from 'react-dom/client'
import './style.css'

const code = location.hash.slice(1)
history.replaceState(null, '', '/')
let token = ''
let dirty = false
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
    if (response.status === 401 && key === token) window.location.reload()
    throw new Error(({400:'Check the values and inheritance graph.',401:'Request a new link in Minecraft.',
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

function Table({page,open,me}:{page:string,open:(kind:string,id:string)=>void,me?:Profile}) {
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
  const filtered=rows?.filter(r=>Object.values(r).some(v=>v.toLowerCase().includes(q.toLowerCase())))
  return <section className="surface">
    {manage&&<Manage key={selected?.index??0} page={page} server={me!.server} row={selected?.row} saved={()=>refresh(v=>v+1)}/>}
    <div className="toolbar"><input value={q} onChange={e=>search(e.target.value)} placeholder="Search this page" aria-label="Search this page"/>
    <button onClick={()=>refresh(version+1)}>Refresh</button></div>
    {error ? <p role="alert">{error}</p> : !rows ? <p>Loading records…</p> : !filtered?.length ?
      <div className="empty">{q?'No matches on this page.':'No records to display.'}</div> :
      <div className="scroll"><table><thead><tr>{manage&&<th>Action</th>}{columns.map(k=><th key={k}>{format(k)}</th>)}</tr></thead>
      <tbody>{filtered.map((row,i)=><tr key={i}>{manage&&<td><button className="link" onClick={()=>select(s=>({row,index:(s?.index??0)+1}))}>Select</button></td>}{columns.map(k=>{
        const v=row[k]??''
        const display=['created','recorded','started','ended','expires','ends','first_join','last_seen','heartbeat','resolved','revoked_at'].includes(k)
          ? Number(v)>9e15?'Permanent':Number(v)?new Date(Number(v)).toLocaleString():'—':v || '—'
        const link=page==='players'&&k==='username' || page==='ranks'&&k==='id'
        return <td key={k}>{link?<button className="link" onClick={()=>open(page==='players'?'user':'rank',row.id)}>{display} ↗</button>:display}</td>
      })}</tr>)}</tbody></table></div>}
    <div className="toolbar"><small>Page {1+offset/50}</small><span className="spacer"/>
      <button disabled={!offset} onClick={()=>move(offset-50)}>Previous</button>
      <button disabled={rows?.length!==50} onClick={()=>move(offset+50)}>Next</button>
    </div></section>
}
function Overview({open}:{open:(kind:string,id:string)=>void}) {
  const [data,set]=useState<Record<string,number>>()
  const [error,warn]=useState('')
  useEffect(()=>{api<Record<string,number>>('summary').then(set).catch(e=>warn(e.message))},[])
  return <>{error&&<p role="alert">{error}</p>}<div className="stats">
    {Object.entries({players:'Player profiles',ranks:'Ranks',reports:'Open reports',punishments:'Punishment records'}).map(([k,title])=>
      <div key={k}><span>{title}</span><strong>{data?.[k]?.toLocaleString()??'—'}</strong></div>)}
    </div><h2>Recent activity</h2><Table page="audit" open={open}/></>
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
  dirty=pending.length>0
  async function load(){
    wait(true);warn('');set(undefined)
    try {set(await api<Preview>('policy?'+new URLSearchParams({kind,owner})))}
    catch(e){warn((e as Error).message)}finally{wait(false)}
  }
  useEffect(()=>{if(owner)void load()},[])
  async function apply(){
    wait(true);warn('')
    try {await api('policy',{revision:data?.revision,edits:pending});stage([]);success(true);await load()}
    catch(e){warn((e as Error).message)}finally{wait(false)}
  }
  const rows=data?.rules.filter(r=>r.pattern.includes(query))
  return <><section className="surface form">
    <div className="toolbar"><select value={kind} disabled={dirty||busy} onChange={e=>{setKind(e.target.value);set(undefined);setOwner('');inherit(false)}}>
      <option value="rank">Rank</option><option value="user">Player UUID</option></select>
      <input value={owner} disabled={dirty||busy} onChange={e=>{setOwner(e.target.value);set(undefined)}} aria-label="Subject"/>
      <button disabled={!owner||dirty||busy} onClick={load}>Load policy</button></div>
    {error&&<p role="alert">{error}</p>}{saved&&<p className="ok">Changes committed.</p>}
    {data&&<><div className="toolbar"><small>Revision {data.revision}</small>
      <input placeholder="Search nodes" value={query} onChange={e=>search(e.target.value)}/></div>
      {kind==='rank'&&<p>Parents · {data.parents[owner]?.join(', ')||'None'}</p>}
      {rows?.length?<div className="scroll"><table><thead><tr><th>Node</th><th>State</th><th>Context</th><th>Expires</th></tr></thead>
      <tbody>{rows.map((r,i)=><tr key={i}><td>{r.pattern}</td><td className={r.allow?'ok':'bad'}>{r.allow?'Allow':'Deny'}</td>
        <td>{Object.entries(r.context).map(a=>a.join('=')).join(', ')||'Any'}</td>
        <td>{r.expiry>9e15?'Permanent':new Date(r.expiry).toLocaleString()}</td></tr>)}</tbody></table></div>:
        <p>No matching explicit nodes.</p>}
      {write?<form onSubmit={e=>{
        e.preventDefault();success(false)
        stage([...pending,{kind:parent?'parent':kind,owner,node,context,duration,action}]);nodeChange('')
      }}>
        <h2>Stage a change</h2><div className="fields">
          {kind==='rank'&&<label>Type<select value={parent?'parent':'node'} onChange={e=>{inherit(e.target.value==='parent');choice('allow')}}>
            <option value="node">Permission</option><option value="parent">Inheritance</option></select></label>}
          <label>{parent?'Parent rank':'Node'}<input value={node} onChange={e=>nodeChange(e.target.value)} required/></label>
          <label>State<select value={action} onChange={e=>choice(e.target.value)}><option value="allow">{parent?'Add':'Allow'}</option>
            {!parent&&<option value="deny">Deny</option>}<option value="remove">Remove</option></select></label>
          {!parent&&<><label>Context<input placeholder="server=hub,world=spawn" value={context} onChange={e=>scope(e.target.value)}/></label>
          <label>Duration<input value={duration} onChange={e=>term(e.target.value)} required/></label></>}
          <button disabled={busy||pending.length>=100}>Add to preview</button></div></form>:<p>Read-only access</p>}
    </>}
    {dirty&&<div className="preview"><h2>Unsaved changes</h2>{pending.map((v,i)=><p key={i}>{v.action} · {v.kind} · {v.node} · {v.context || 'any context'} · {v.duration}</p>)}
      <div className="toolbar"><button disabled={busy} onClick={()=>stage([])}>Discard</button><button className="primary" disabled={busy} onClick={apply}>Apply all changes</button></div></div>}
  </section></>
}
function App(){
  const [me,identify]=useState<Profile>()
  const [page,go]=useState('overview')
  const [initial,select]=useState(['rank','default'])
  const [error,warn]=useState('')
  const [dark,toggle]=useState(matchMedia('(prefers-color-scheme:dark)').matches)
  useEffect(()=>{
    if(!code)return
    api<{token:string}>('redeem',{},code).then(async value=>{
      token=value.token
      const user=await api<Profile>('me')
      identify(user)
      setTimeout(()=>location.reload(),Math.max(0,user.expires-Date.now()))
    }).catch(e=>warn(e.message))
  },[])
  function open(kind:string,id:string){select([kind,id]);go('policy')}
  if (!me) return <div className="center" data-dark={dark}><section className="login surface"><Mark/>
    <h1>Network administration</h1><p>{error|| (code?'Checking your private link…':'Open a private link from Minecraft to sign in.')}</p>
    <code>/rivecore editor</code><p>Links expire after 60 seconds and work once.</p></section></div>
  return <div className="layout" data-dark={dark}><aside><Mark/><nav>{groups.map(([heading,...ids])=>
    <section key={heading}><h3>{heading}</h3>{ids.map(id=>
      <button key={id} aria-current={page===id?'page':undefined} onClick={()=>{
        if (!dirty || confirm('Discard unsaved changes?')) {dirty=false;go(id)}
      }}>{labels[id]}</button>)}</section>)}</nav>
    <button className="logout" onClick={async()=>{await api('logout',{});dirty=false;location.reload()}}>Sign out</button></aside>
    <main><header><span className="status">{me.server}</span><span className="spacer"/><span>{me.name} · {me.write?'Editor':'Viewer'}</span>
    <button onClick={()=>toggle(!dark)}>{dark?'Light':'Dark'} mode</button></header>
    <h1>{labels[page]}</h1>
    {page==='overview'?<Overview open={open}/>:page==='policy'?<Policy initial={initial} write={me.write}/>:
    page==='settings'?<section className="surface form"><h2>Session</h2><p>{me.name} · {me.server}</p>
      <p>Expires at {new Date(me.expires).toLocaleTimeString()}</p><p>Server settings are managed in the RiveCore configuration files.</p></section>:
    <Table key={page} page={page} open={open} me={me}/>}</main></div>
}
createRoot(document.getElementById('root')!).render(<App/>)
