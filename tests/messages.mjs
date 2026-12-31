// Protocol 779. Two disposable, whitelisted players on a loopback-only Paper instance.
import assert from 'node:assert/strict'
import {setTimeout as pause} from 'node:timers/promises'
import {readFileSync} from 'node:fs'
import {connect} from './client.mjs'
import {paperFixture} from './paper-fixture.mjs'

import {message,parts} from './components.mjs'
const accounts=[{name:'RiveTest',uuid:'bb5f4590-d8e9-3b38-a12f-0947cf4bc540'},
                {name:'SecondTest',uuid:'dc9b6354-99fb-32f8-9d1c-f70bbea9ccfb'}]
const {dir,server,ready,stop}=paperFixture('decision',accounts,{legacyMessages:true})
const clients=[]
const log=()=>readFileSync(dir+'/server.log','utf8')
const prefix='| RiveMC | '
async function until(condition,description,timeout=7500) {
  const until=Date.now()+timeout
  do {
    const v=condition()
    if(v) return v
    if(server.exitCode!==null) break
    await pause(75)
  } while(Date.now()<until)
  throw Error('Waiting for '+description+'\n'+clients.flatMap(c=>c.messages.slice(-5).map(m=>m.text)).join('\n'))
}
async function join(account) {
  let joined=false
  const messages=[],completions=new Map()
  let seq=0
  const socket=connect(account.name,{joined:()=>{joined=true},message:()=>{},packet:(id,body)=>{
    if(id===16) completions.set(body[0],body)
    if(id===125) {
      const chunks=parts(message(body))
      messages.push({chunks,text:chunks.map(c=>c.text).join('')})
    }
  }})
  const client={...socket,messages,
    command(cmd) { messages.length=0;socket.command('rivecore:'+cmd) },
    expect(text) { return until(()=>messages.find(m=>m.text.includes(text)),account.name+' '+text) },
    async tab(cmd,yes=[],no=[]) {
      const id=++seq
      socket.suggest(id,cmd)
      if (yes.length===0) {
        // Paper suppresses empty responses. Wait for a known nonempty follow-up, then check the original ID.
        await pause(150)
        socket.suggest(++seq,'rank cr')
        await until(()=>completions.get(seq)?.includes('create'),'completion barrier')
        await pause(150)
      }
      const data=yes.length?await until(()=>completions.get(id),'completion '+cmd):(completions.get(id)??Buffer.alloc(0))
      for(const word of yes) assert.ok(data.includes(word),'Missing '+word+' for '+cmd+' '+data.toString())
      for(const word of no) assert.ok(!data.includes(word),'Unexpected '+word+' for '+cmd)
      await pause(180)
    }}
  clients.push(client)
  await until(()=>joined,'join '+account.name,25000)
  return client
}
function action(msg,label) {
  const part=msg.chunks.find(c=>c.text===label && c.click_event)
  assert.equal(part?.hover_event?.action,'show_text')
  assert.equal(part.click_event.action,'run_command')
  return part.click_event.command.replace(/^\/rivecore:/,'')
}
function bodyColor(msg,expected) {
  assert.ok(msg.text.startsWith(prefix) && !msg.text.startsWith(prefix+' '),msg.text)
  let pos=0
  for (const part of msg.chunks) {
    if(pos>=prefix.length && part.text.trim()) {
      assert.equal(part.color,expected,JSON.stringify(part))
      assert.ok(!part.bold)
    }
    pos+=part.text.length
  }
}
try {
  await until(ready,'startup',120000)
  const consoleCommand=cmd=>server.stdin.write('rivecore:'+cmd+'\n')
  const owner=accounts[0].uuid
  consoleCommand('rank setprefix owner &6Owner &8| &b')
  consoleCommand('ogrant '+owner+' owner permanent scope=local test')
  consoleCommand('permission user '+owner+' set rivecore.* true')
  consoleCommand('permission user '+owner+' set rivecore.policy.root true')
  for (const node of ['command.tpaccept','command.tpdeny','command.msg','command.mail'])
    consoleCommand('permission user '+accounts[1].uuid+' set rivecore.'+node+' true')
  await until(()=>log().includes('to use rivecore.command.msg.'),'console bootstrap')
  const b=await join(accounts[1])
  const a=await join(accounts[0])
  await b.expect('Owner | RiveTest')
  a.command('give')
  bodyColor(await a.expect('Usage: /give <player> <material> [count]'),'red')
  a.command('fly')
  const flight=await a.expect('Enabled flight for Owner | RiveTest.')
  assert.equal(flight.chunks.find(p=>p.text.includes('RiveTest')).color,'aqua')
  a.command('fly')
  await a.expect('Disabled flight for Owner | RiveTest.')
  a.command('rank create artist')
  bodyColor(await a.expect('Created rank artist.'),'green')
  a.command('rank delete artist')
  bodyColor(await a.expect('Deleted rank artist.'),'green')
  a.command('rank')
  const title=await a.expect('---------- Ranks ----------')
  assert.ok(title.chunks.some(p=>p.color==='gold' && p.strikethrough && p.bold))
  const row=await a.expect('/rank create <rank> - Create a rank')
  assert.ok(row.chunks.some(p=>p.click_event?.action==='suggest_command' && p.hover_event))
  const next=action(await a.expect('Page 1 of 3'),'----------')
  a.command(next)
  await a.expect('Page 2 of 3')
  a.command('permission')
  await a.expect('/permission user <player> check')
  b.command('rivecore help')
  await b.expect('Page 1 of')
  assert.ok(!b.messages.some(m=>m.text.includes('/rivecore reload')))
  b.command('rivecore status')
  bodyColor(await b.expect('Access denied.'),'red')
  a.command('rivecore version')
  await a.expect('Local 0.1.0')
  await pause(2400)
  a.command('rivecore modules')
  const modules=await a.expect('Active modules are ')
  assert.ok(modules.chunks.some(p=>p.color==='gold' && p.text.includes('Permissions')))
  assert.ok(!modules.text.includes('Network'))
  a.command('rivecore status')
  const status=await a.expect('Server: local')
  assert.match(status.text,/RiveCore status\n■ Server: local\n■ Schema: 23\n■ Driver: /)
  for(const [label,color] of [['■','gold'],['Server','yellow'],['local','green']])
    assert.ok(status.chunks.some(p=>p.text.includes(label) && p.color===color),label)
  await pause(1500)
  a.command('adminchat Test <red>&c')
  const admin=await a.expect('[Admin Chat] Owner | RiveTest › Test <red>&c')
  assert.equal(admin.chunks.find(p=>p.text.includes('RiveTest')).color,'aqua')
  assert.equal(admin.chunks.find(p=>p.text.includes('Test <red>')).color,'white')
  assert.ok(!b.messages.some(m=>m.text.includes('[Admin Chat]')))
  a.command('report SecondTest <green>&eLiteral')
  const ticket=await a.expect('Submitted ticket ')
  const id=ticket.text.match(/[a-f0-9-]{36}/)?.[0]
  assert.ok(id)
  a.command('reportinfo '+id)
  const report=await a.expect('Report ID: '+id)
  assert.ok(report.text.includes('Reported by: Owner | RiveTest'))
  assert.ok(report.text.includes('Reported player: SecondTest'))
  assert.ok(report.text.includes('Assigned to: Unassigned'))
  assert.ok(report.text.includes('Reason: <green>&eLiteral'))
  assert.ok(!report.text.includes('Report['))
  await pause(1600)
  a.command('permission proxy')
  await a.expect('/velocity info: velocity.command.info')
  a.command('permission user RiveTest info')
  await a.expect('Permission: rivecore.*')
  await a.expect('Rank: owner')
  await pause(1800)
  await a.tab('rank ',['create','list'],['SecondTest'])
  await a.tab('permission user ',['SecondTest'])
  await a.tab('permission user SecondTest set vel',['velocity.command.*','velocity.command.info'])
  await a.tab('permission group ',['owner'],['SecondTest'])
  await a.tab('give SecondTest dia',['DIAMOND'],['SecondTest'])
  await a.tab('give SecondTest stone ',['64'],['SecondTest'])
  await a.tab('msg SecondTest ',[],['SecondTest','RiveTest'])
  await a.tab('eco give SecondTest ',[],['SecondTest','RiveTest'])
  await a.tab('itemname ',[],['SecondTest','RiveTest'])
  await a.tab('vanish ',[],['SecondTest','RiveTest'])
  await a.tab('fly ',['SecondTest'])
  await a.tab('rank setstaff owner ',['true','false'],['SecondTest'])
  await a.tab('mail send ',['SecondTest'])
  await a.tab('settings sidebar ',['on','off'],['SecondTest'])
  a.command('msg SecondTest <red>&cLiteral')
  await b.expect('Owner | RiveTest → SecondTest • <red>&cLiteral')
  const request=async()=>{
    b.messages.length=0
    a.command('tpa SecondTest')
    return b.expect('Owner | RiveTest requested a teleport')
  }
  const first=await request()
  const second=await request()
  b.command(action(first,'[Accept]'))
  await b.expect('no longer active')
  b.command(action(second,'[Deny]'))
  await a.expect('SecondTest declined your teleport request.')
  await pause(2600)
  a.command('mail clear')
  const prompt=await a.expect('Delete all current mail?')
  a.command(action(prompt,'[Cancel]'))
  await a.expect('Kept your mail.')
  a.command(action(prompt,'[Confirm]'))
  await a.expect('confirmation has expired')
  await pause(3000)
  b.command('mail send RiveTest older')
  await b.expect('Sent mail to Owner | RiveTest.')
  a.command('mail clear')
  const pending=await a.expect('Delete all current mail?')
  b.command('mail send RiveTest newer')
  await b.expect('Sent mail to Owner | RiveTest.')
  a.command(action(pending,'[Confirm]'))
  await a.expect('Deleted 1 mail message(s).')
  a.command('mail read')
  await a.expect('Mail from SecondTest • newer')
  await pause(3200)
  a.command('baltop')
  await a.expect('Balance for Owner | RiveTest')
  a.command('sethome testing')
  await a.expect('Saved home testing')
  await a.tab('home ',['testing'],['SecondTest'])
  a.command('delhome testing')
  await a.expect('Deleted home testing')
  await a.tab('home ',[],['testing','SecondTest'])
  await pause(3000)
  a.command('staff')
  await until(()=>a.menu.matches('Staff tools',['Teleport','Movement','Visit a player','Left-click','Choose a player']),'staff lore')
  assert.ok(!log().includes('failed: '),'Unexpected command failure')
  console.log('Paper passed legacy messages, exact prefix, colors, ranked names, help, status, reports, admin chat, 16 tab completions, mail, stale buttons and staff lore')
} finally {
  clients.forEach(c=>c.close())
  await stop()
}
