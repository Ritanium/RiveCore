// Local Paper profile for the default SQLite configuration. Keep raw recordings private.
import assert from 'node:assert/strict'
import {execFile} from 'node:child_process'
import {createHash} from 'node:crypto'
import {readFileSync} from 'node:fs'
import {DatabaseSync} from 'node:sqlite'
import path from 'node:path'
import {setTimeout as pause} from 'node:timers/promises'
import {promisify,stripVTControlCharacters} from 'node:util'
import {connect} from './client.mjs'
import {paperFixture,profileClientLimit} from './paper-fixture.mjs'

const run=promisify(execFile)
function account(index) {
  const name='MenuTest'+String(index).padStart(2,'0')
  // Match Java's offline player name UUID format for this disposable whitelist.
  const bytes=createHash('md5').update('OfflinePlayer:'+name).digest()
  bytes[6]=(bytes[6]&15)|48
  bytes[8]=(bytes[8]&63)|128
  const uuid=bytes.toString('hex').replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/,'$1-$2-$3-$4-$5')
  return {name,uuid}
}
const args=process.argv.slice(2)
const refresh=args.length===1 && args[0]==='--permissions'
assert.ok(!args.length || refresh || (args.length===2 && args[0]==='--clients' && /^[1-9]\d*$/.test(args[1])
  && Number(args[1])<=profileClientLimit),'Use --permissions or --clients with an integer from 1 to '+profileClientLimit)
const workloads=refresh?[profileClientLimit]:args.length?[Number(args[1])]:[2,12]
const accounts=Array.from({length:Math.max(...workloads)},(_,i)=>account(i+1))
const {dir,server,ready,stop}=paperFixture('profile',accounts,{serviceCheck:refresh?'permission-load':undefined})
const clients=[]
const options={cwd:dir,timeout:25000,windowsHide:true}
async function until(check,description,timeout=6500) {
  const deadline=performance.now()+timeout
  while (!check()) {
    if (server.exitCode!==null || performance.now()>deadline) throw Error('Waiting for '+description)
    await pause(timeout>10000?100:10)
  }
}
async function add({name},index=clients.length) {
  let ready=false
  const entry={name}
  entry.client=connect(name,{joined:()=>{ready=true},message:text=>{
    if (text.includes('Schema:')) entry.allowed=true
    if (text.includes('Access denied')) entry.allowed=false
  }})
  clients[index]=entry
  await until(()=>ready,name+' login',25000)
}
async function visit({name,client}) {
  const begin=performance.now()
  client.command('rivecore:profile --menu')
  await until(()=>client.menu.matches('Player profile',[name,'Current session']),name+' profile')
  const elapsed=performance.now()-begin
  client.menu.click(49)
  await until(()=>client.menu.isClosed(),name+' close')
  return elapsed
}
function diagnostics() {
  const log=stripVTControlCharacters(readFileSync(dir+'/server.log','utf8'))
  return Array.from(log.matchAll(/Queued: (\d+)[\s\S]{0,400}?Rejected: (\d+)/g),
    m=>({queued:Number(m[1]),rejected:Number(m[2])}))
}
async function measureRefresh() {
  for (const player of accounts) await add(player)
  const db=new DatabaseSync(dir+'/plugins/RiveCore/core.db',{readOnly:true,timeout:1500})
  const permission='rivecore.admin.status'
  const update=(target,value)=>server.stdin.write('rivecore:permission '+target+' set '+permission+' '+value+'\n')
  const commits=db.prepare("SELECT COUNT(*) AS n FROM audit_logs WHERE action_name='permission.rank'")
  const stats=()=>{
    const log=stripVTControlCharacters(readFileSync(dir+'/server.log','utf8'))
    return Array.from(log.matchAll(/Batches: (\d+)[\s\S]{0,180}?Accounts: (\d+)[\s\S]{0,180}?Pending: (\d+)[\s\S]{0,180}?Discarded: (\d+)/g),
      m=>({batches:Number(m[1]),accounts:Number(m[2]),pending:Number(m[3]),discarded:Number(m[4])}))
  }
  async function snapshot() {
    const index=stats().length
    server.stdin.write('rivecore:rivecore diagnostics\nminecraft:tick query\n')
    await until(()=>stats().length>index,'permission diagnostics')
    const current=stats()[index]
    assert.equal(current.pending,0,'unsettled refresh after status checks')
    assert.equal(diagnostics().at(-1).rejected,0,'SQL queue rejection')
    return current
  }
  let probes=0,lastProbe=0
  // Preserve Paper's normal command rate limit even when convergence takes several ticks.
  const readyToProbe=()=>pause(Math.max(0,1150-(performance.now()-lastProbe)))
  async function probe() {
    lastProbe=performance.now()
    for (const entry of clients) {
      entry.allowed=undefined
      entry.client.command('rivecore:rivecore status')
    }
    await until(()=>clients.every(c=>c.allowed!==undefined),'all status responses')
    probes+=clients.length
    return clients.map(c=>c.allowed)
  }
  async function verify(value,writes,whileEditing=false) {
    const expected=clients.map((_,index)=>index===0 || (index!==1 && value))
    const names=clients.filter((_,i)=>expected[i]).map(c=>c.name).join(',')
    const allowed=()=>Array.from(readFileSync(dir+'/server.log','utf8')
      .matchAll(/\[RiveServiceCheck\] Status allowed \[([^\]]*)\]/g)).at(-1)?.[1]
    const [elapsed,during]=await Promise.all([
      until(()=>commits.get().n===writes && allowed()===names,'effective group permissions '+writes,9000)
        .then(()=>performance.now()),
      whileEditing?probe():undefined
    ])
    if (during) assert.deepEqual(during.slice(0,2),[true,false],'individual overrides during group edit')
    await readyToProbe()
    assert.deepEqual(await probe(),expected,'status permission by account')
    assert.equal(allowed(),names,'permissions changed after convergence')
    return elapsed
  }
  try {
    update('user '+accounts[0].uuid,true)
    update('user '+accounts[1].uuid,false)
    await until(()=>db.prepare("SELECT COUNT(*) AS n FROM permission_rules WHERE kind='user' AND node=?").get(permission).n===2,'two user overrides')
    await verify(false,0)
    const file='permission-refresh.jfr'
    const {stdout}=await run('jcmd',[String(server.pid),'JFR.start','name=permissions','settings=profile','filename='+file],options)
    assert.match(stdout,/Started recording/)
    let before=await snapshot(),writes=0
    for (let round=0;round<8;round++) {
      const value=round%2===0
      const updates=round%4<2?[value]:[value,!value,value]
      await readyToProbe()
      const start=performance.now()
      for (const grant of updates) update('group default',grant)
      writes+=updates.length
      const elapsed=await verify(value,writes,true)-start
      const after=await snapshot()
      const batches=after.batches-before.batches
      assert.ok(batches>=1 && batches<=updates.length,'unexpected account SQL job count')
      assert.equal(after.accounts-before.accounts,batches*accounts.length)
      console.log({round:round+1,changes:updates.length,batches,convergedMs:Math.round(elapsed),
        discarded:after.discarded-before.discarded})
      before=after
      if (round===2 || round===5) {
        const index=value?1:0
        const who=accounts[index]
        clients[index].client.close()
        const open=db.prepare('SELECT 1 FROM player_sessions WHERE player=? AND ended IS NULL')
        await until(()=>!open.get(who.uuid),who.name+' logout')
        await add(who,index)
        await verify(value,writes)
        before=await snapshot()
      }
    }
    await run('jcmd',[String(server.pid),'JFR.stop','name=permissions'],options)
    const report=await run('java',[path.resolve('tests/ServerProfile.java'),file],options)
    console.log(report.stdout)
    console.log({clients:clients.length,writes,probes,reconnects:2,rejected:0})
  } finally {db.close()}
}
async function measure(count) {
  while (clients.length<count) await add(accounts[clients.length])
  const batch=()=>Promise.all(clients.map(visit))
  await batch()
  await pause(1200)
  const before=diagnostics().length
  const file='menus-'+count+'.jfr'
  const {stdout}=await run('jcmd',[String(server.pid),'JFR.start','settings=profile','duration=30s',
    'jdk.SocketRead#threshold=0ms','jdk.SocketWrite#threshold=0ms','filename='+file],options)
  assert.match(stdout,/Started recording/)
  const start=performance.now()
  const samples=[]
  for (let round=0;round<20;round++) {
    if (round%4===0) server.stdin.write('rivecore:rivecore diagnostics\nminecraft:tick query\n')
    samples.push(...await batch())
    const remaining=start+1500*(round+1)-performance.now()
    if (remaining>0) await pause(remaining)
  }
  const duration=performance.now()-start
  // The fifth periodic sample precedes the last four batches. Read the cumulative rejection count once more.
  server.stdin.write('rivecore:rivecore diagnostics\n')
  await pause(1500)
  samples.sort((a,b)=>a-b)
  const percentile=q=>Math.round(samples[Math.ceil(q*samples.length)-1])
  console.log({count,requests:samples.length,elapsedMs:Math.round(duration),median:percentile(.5),
    p95:percentile(.95),max:percentile(1)})
  const queue=diagnostics().slice(before)
  assert.equal(queue.length,6,'Missing SQL diagnostics')
  assert.ok(queue.every(s=>s.rejected===0),'SQL worker rejected a task')
  console.log('SQL diagnostics',queue.length,'maximum sampled queue depth',Math.max(...queue.map(s=>s.queued)),'rejected 0')
  const report=await run('java',[path.resolve('tests/ServerProfile.java'),file],options)
  console.log(report.stdout)
  assert.match(report.stdout,/with profile lookup frames 0\b/,'Unexpected profile-dependent network I/O')
}
try {
  await until(ready,'Paper startup',120000)
  if (refresh) await measureRefresh()
  else for (const count of workloads) await measure(count)
} finally {
  for (const {client} of clients) client.close()
  await stop()
}
