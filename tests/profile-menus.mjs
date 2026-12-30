// Local Paper profile for the default SQLite configuration. Keep raw recordings private.
import assert from 'node:assert/strict'
import {execFile} from 'node:child_process'
import {createHash} from 'node:crypto'
import {readFileSync} from 'node:fs'
import path from 'node:path'
import {setTimeout as pause} from 'node:timers/promises'
import {promisify} from 'node:util'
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
assert.ok(!args.length || (args.length===2 && args[0]==='--clients' && /^[1-9]\d*$/.test(args[1])
  && Number(args[1])<=profileClientLimit),'Use --clients with an integer from 1 to '+profileClientLimit)
const workloads=args.length?[Number(args[1])]:[2,12]
const accounts=Array.from({length:Math.max(...workloads)},(_,i)=>account(i+1))
const {dir,server,ready,stop}=paperFixture('profile',accounts)
const clients=[]
const options={cwd:dir,timeout:25000,windowsHide:true}
async function until(check,description,timeout=6500) {
  const deadline=performance.now()+timeout
  while (!check()) {
    if (server.exitCode!==null || performance.now()>deadline) throw Error('Waiting for '+description)
    await pause(timeout>10000?100:10)
  }
}
async function add({name}) {
  let ready=false
  const client=connect(name,{joined:()=>{ready=true},message:()=>{}})
  clients.push({name,client})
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
  const log=readFileSync(dir+'/server.log','utf8')
  return Array.from(log.matchAll(/QueueStats\[workers=\d+, active=\d+, queued=(\d+), capacity=\d+, completed=\d+, rejected=(\d+)\]/g),
    m=>({queued:Number(m[1]),rejected:Number(m[2])}))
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
  for (const count of workloads) await measure(count)
} finally {
  for (const {client} of clients) client.close()
  await stop()
}
