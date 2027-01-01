// Run from the repository root. Requires an already accepted, cached Paper 26.4.1 fixture.
import assert from 'node:assert/strict'
import {randomUUID} from 'node:crypto'
import {readFileSync} from 'node:fs'
import {stripVTControlCharacters} from 'node:util'
import {paperFixture} from './paper-fixture.mjs'
import {DatabaseSync} from 'node:sqlite'
import {setTimeout as pause} from 'node:timers/promises'
import {connect} from './client.mjs'
import {message as component,parts} from './components.mjs'

const accounts=[
  {name:'RiveTest',uuid:'bb5f4590-d8e9-3b38-a12f-0947cf4bc540'},
  {name:'SecondTest',uuid:'dc9b6354-99fb-32f8-9d1c-f70bbea9ccfb'}
]
const [reviewer,issuer]=accounts.map(a=>a.uuid)
const subject=randomUUID()
const scenario=process.argv[2]
assert.ok(process.argv.length<=3 && [undefined,'--interruptions','--retention','--retention-disabled',
  '--social-spy','--placeholders','--attachments','--playtime','--settings','--duty-time'].includes(scenario),
  'Use one supported fixture scenario at a time')
const interruptionsOnly=scenario==='--interruptions'
const disableProfiles=scenario==='--retention-disabled'
const retention=disableProfiles || scenario==='--retention'
const customSpy=scenario==='--social-spy'
if (customSpy) accounts.push({name:'ThirdTest',uuid:'fa445202-7ae6-3f25-bde7-f95b62a28cb8'})
const serviceCheck=scenario==='--placeholders'?'placeholder-overrides':scenario==='--attachments'?'attachments':undefined
const {dir,server,ready,stop}=paperFixture('decision',accounts,{retention,disableProfiles,customSpy,serviceCheck})
let db
const clients=[]
const consoleCommand=command=>server.stdin.write('rivecore:'+command+'\n')
const one=(query,...params)=>db.prepare(query).get(...params)
async function until(check,description,limit=6500) {
  const deadline=Date.now()+limit
  do {
    assert.equal(server.exitCode,null,'Paper stopped. See the private fixture log')
    const value=check()
    if (value) return value
    await pause(60)
  } while(Date.now()<deadline)
  throw Error('Timed out waiting for '+description)
}
async function inventory(stage) {
  // Ask Paper itself, independently of the client's cached inventory packets.
  let response=''
  function collect(chunk) { response=(response+chunk).slice(-8192) }
  server.stdout.on('data',collect)
  try {
    server.stdin.write('minecraft:execute at RiveTest unless entity @e[type=minecraft:item,distance=..3] unless items entity RiveTest player.cursor * run minecraft:data get entity RiveTest Inventory\n')
    return await until(()=>stripVTControlCharacters(response).match(/RiveTest has the following entity data: (\[.*\])\r?\n/)?.[1],
      'no nearby drops, empty cursor and inventory data '+stage)
  } finally {
    server.stdout.off('data',collect)
  }
}
async function deniedClicks(menu,expected) {
  // Quick move, secondary click, hotbar swap, throw, double click and pickup from the player inventory.
  for (const [slot,mode,button] of [[1,1,0],[1,0,1],[1,2,0],[1,4,1],[1,6,0],[81,1,0],[81,0,0]]) {
    menu.click(slot,mode,button)
    await pause(140)
    menu.expect('Inspect player',['SecondTest'])
    assert.equal(await inventory('after '+[slot,mode,button]),expected)
  }
}
async function permission(id,node,value=true) {
  consoleCommand('permission user '+id+' set rivecore.'+node+' '+value)
  await until(()=>one("SELECT allowed FROM permission_rules WHERE kind='user' AND owner_id=? AND node=?",id,'rivecore.'+node)?.allowed===Number(value),node)
}
async function join(name) {
  let ready=false
  const inbox=[]
  const decoded=scenario==='--duty-time'||scenario==='--playtime'
  const client=connect(name,{joined:()=>{ready=true},message:text=>{if (!decoded) inbox.push(text)},packet:(id,body)=>{
    if (decoded && id===125) inbox.push(parts(component(body)).map(p=>p.text).join(''))
  }})
  clients.push(client)
  await until(()=>ready,name+' login',25000)
  const {menu}=client
  function command(value) {
    inbox.length=0
    client.command(value.startsWith('chat>')?value:'rivecore:'+value)
  }
  async function message(text) {
    const line=await until(()=>inbox.find(line=>line.includes(text)),name+' message '+text)
    inbox.length=0
    return line
  }
  async function click(title,item,slot) {
    await until(()=>menu.matches(title,[item]),name+' menu '+title+' / '+item)
    inbox.length=0
    menu.click(slot)
    await until(()=>!menu.matches(title,[item]),name+' leaving '+title)
  }
  return {command,click,message,menu,leave:client.close,received:text=>inbox.some(line=>line.includes(text)),
    count:text=>inbox.filter(line=>line.includes(text)).length}
}
function durationMillis(line) {
  const match=line.match(/(\d+)d (\d+)h (\d+)m (\d+)\.(\d{3})s/)
  assert.ok(match,'expected a formatted duration in '+line)
  const [,days,hours,minutes,seconds,millis]=match.map(Number)
  return (((days*24+hours)*60+minutes)*60+seconds)*1000+millis
}
async function run() {
  await until(ready,'Paper startup',120000)
  db=new DatabaseSync(dir+'/plugins/RiveCore/core.db',{readOnly:true,timeout:1500})
  if (retention) return checkRetention()
  if (customSpy) return checkSocialSpy()
  if (serviceCheck==='attachments') return checkAttachments()
  if (serviceCheck==='placeholder-overrides') return checkPlaceholders()
  if (scenario==='--playtime') return checkPlaytime()
  if (scenario==='--settings') return checkSettings()
  if (scenario==='--duty-time') return checkDutyTime()
  for (const {uuid} of accounts) {
    const rank=uuid===reviewer?'senior_moderator':'moderator'
    consoleCommand('ogrant '+uuid+' '+rank+' permanent scope=local fixture')
    await until(()=>one('SELECT 1 FROM rank_grants WHERE player=?',uuid),'moderator grant')
    for (const node of ['punishment.warn','punishment.history','punishment.edit','punishment.evidence',
        'command.claimreport','command.assignreport','command.closereport','command.reports']) await permission(uuid,node)
  }
  for (const node of ['punishment.revoke','punishment.appeal.review','staff.mode','command.inspect'])
    await permission(reviewer,node)
  await permission(issuer,'staff.vanish')
  if (interruptionsOnly) {
    await permission(reviewer,'permission.manage')
    await permission(reviewer,'command.profile.others')
  }
  const a=await join(accounts[0].name)
  let b=await join(accounts[1].name)
  server.stdin.write('minecraft:item replace entity RiveTest hotbar.0 with minecraft:stone 17\n')
  server.stdin.write('minecraft:item replace entity RiveTest hotbar.8 with minecraft:diamond 5\n')
  const expected=await inventory('before interaction')
  assert.match(expected,/Slot: 0b, id: "minecraft:stone", count: 17/)
  assert.match(expected,/Slot: 8b, id: "minecraft:diamond", count: 5/)
  if (interruptionsOnly) return interruptions(a,b,expected)
  b.command('warn '+subject+' test warning')
  const id=await until(()=>one('SELECT id FROM punishments WHERE player=?',subject)?.id,'local warning')
  const current=()=>one('SELECT * FROM punishments WHERE id=?',id)
  const audits=action=>one('SELECT COUNT(*) AS n FROM audit_logs WHERE action_name=?',action).n
  const conflict='State changed or already exists'
  const cancel=()=>a.click('Confirm','Cancel',49)
  const confirm=()=>a.click('Confirm',id,0)
  async function edit(reason) {
    a.command('editpunishment '+id)
    await a.click('Choose duration','Keep current expiry',0)
    await a.message('Enter a reason')
    a.command('chat>'+reason)
    await until(()=>a.menu.matches('Confirm',[reason]),'edit preview')
  }
  await edit('cancelled edit')
  await cancel()
  assert.equal(current().reason,'test warning')
  await edit('stale edit')
  b.command('editpunishment '+id+' keep parallel edit')
  await b.message('Updated case')
  await confirm()
  await a.message(conflict)
  assert.equal(current().reason,'parallel edit')
  assert.equal(audits('punish.edit'),1)
  await edit('approved edit')
  await confirm()
  await a.message('Updated case')
  assert.equal(current().reason,'approved edit')
  assert.equal(audits('punish.edit'),2)
  console.log('Case edit cancellation, conflict and commit passed')

  const evidence=()=>one('SELECT COUNT(*) AS n FROM punishment_evidence WHERE punishment=?',id).n
  async function prompt() {
    a.command('evidence '+id)
    await a.click('Evidence','Add evidence',0)
    await a.message('Enter one HTTPS link')
  }
  const url='https://example.invalid/fixture'
  async function add(suffix) {
    await prompt()
    a.command('chat>'+url+suffix)
    await until(()=>a.menu.matches('Confirm',[url+suffix]),'evidence preview')
  }
  await add('/cancel')
  await cancel()
  assert.equal(evidence(),0)
  await add('/stale')
  b.command('evidence '+id+' '+url+'/other')
  await b.message('Evidence saved')
  await confirm()
  await a.message(conflict)
  assert.equal(evidence(),1)
  await add('/reviewed')
  await confirm()
  await a.message('Evidence saved')
  assert.equal(evidence(),2)
  assert.equal(audits('punish.evidence'),2)
  assert.equal(one("SELECT COUNT(*) AS n FROM audit_logs WHERE action_name='punish.evidence' AND new_value LIKE '%example.invalid%'").n,0)
  await prompt()
  await permission(reviewer,'punishment.evidence',false)
  // Wait for the local permission attachment to reflect the console change.
  await pause(900)
  a.command('chat>'+url+'/revoked')
  await a.message('Access denied')
  a.menu.closed()
  assert.equal(evidence(),2)
  assert.equal(audits('command.evidence'),1)
  console.log('Evidence cancellation, conflict, commit and revocation passed')

  consoleCommand('appeal '+id+' synthetic submission')
  const appeal=()=>one('SELECT * FROM punishment_appeals WHERE punishment=?',id)
  await until(()=>appeal()?.decision==='PENDING','appeal submission')
  async function review(response) {
    a.command('appeals')
    await a.click('Pending appeals',id,0)
    await a.click('Review appeal','Approve and revoke',0)
    await a.message('Enter a response')
    a.command('chat>'+response)
    await until(()=>a.menu.matches('Confirm',[response]),'appeal preview')
  }
  await review('cancelled decision')
  await cancel()
  assert.equal(appeal().decision,'PENDING')
  await review('stale decision')
  b.command('editpunishment '+id+' keep changed before appeal')
  await b.message('Updated case')
  await confirm()
  await a.message(conflict)
  assert.equal(appeal().decision,'PENDING')
  assert.equal(current().revoked_at,0)
  await review('final decision')
  await confirm()
  await a.message('Recorded decision')
  assert.equal(appeal().decision,'APPROVED')
  assert.equal(appeal().reviewed_by,reviewer)
  assert.equal(appeal().resolution,'final decision')
  assert.equal(current().revoked_by,reviewer)
  assert.equal(audits('punish.appeal'),1)
  console.log('Appeal cancellation, conflict and atomic revocation passed')

  consoleCommand('request decision fixture')
  const ticket=()=>one('SELECT * FROM reports WHERE reason=?','decision fixture')
  const report=await until(()=>ticket()?.id,'open ticket')
  async function assign() {
    a.command('reports')
    await a.click('Reports','decision fixture',0)
    await a.click('Ticket details','Assign to staff',1)
    await a.click('Assign to staff','SecondTest',1)
    await until(()=>a.menu.matches('Confirm',['SecondTest',report]),'assignment preview')
  }
  a.command('reports')
  await a.click('Reports','decision fixture',0)
  await a.click('Ticket details','Assign to staff',1)
  await a.click('Assign to staff','Search',47)
  await a.message('Enter up to 64 characters')
  a.command('chat>SECOND')
  await until(()=>a.menu.matches('Assign to staff',['SecondTest','Back to all']),'filtered staff list')
  a.menu.expect('Assign to staff',['SecondTest'],['RiveTest'])
  await a.click('Assign to staff','Back to all',51)
  await a.click('Assign to staff','Back',51)
  await a.click('Ticket details','Cancel',49)
  await assign()
  await cancel()
  assert.equal(ticket().assignee,'')
  await assign()
  b.command('claimreport '+report)
  await until(()=>ticket().assignee===issuer,'concurrent claim')
  await a.click('Confirm',report,0)
  await a.message(conflict)
  assert.equal(audits('report.assign'),0)
  b.command('assignreport '+report+' '+reviewer)
  await until(()=>ticket().assignee===reviewer,'delegation to first reviewer')
  a.command('reports')
  await a.click('Reports','decision fixture',0)
  await a.click('Ticket details','Assign to staff',0)
  await a.click('Assign to staff','SecondTest',0)
  await a.click('Confirm',report,0)
  await until(()=>ticket().assignee===issuer,'confirmed assignment')
  assert.equal(audits('report.assign'),2)
  assert.equal(ticket().resolved,0)
  async function resolve(response) {
    b.command('reports')
    await b.click('Reports','decision fixture',0)
    await b.click('Ticket details','Resolve ticket',1)
    await b.message('Enter a resolution')
    b.command('chat>'+response)
    await until(()=>b.menu.matches('Confirm',[report,response]),'resolution preview')
  }
  await resolve('discard resolution')
  await b.click('Confirm','Cancel',49)
  assert.equal(ticket().resolved,0)
  assert.equal(audits('report.resolve'),0)
  await resolve('reviewed resolution')
  await b.click('Confirm',report,0)
  await until(()=>ticket().resolved>0,'resolution commit')
  assert.equal(ticket().resolution,'reviewed resolution')
  assert.equal(ticket().assignee,issuer)
  assert.equal(audits('report.resolve'),1)
  console.log('Ticket navigation, cancellation, claim conflict, assignment and resolution passed')

  // Let the vanilla command spam counter drain between the two workflows.
  await pause(11500)
  const staff=async()=>{
    a.command('staff')
    await a.click('Staff tools','Inspect',0)
    await until(()=>a.menu.matches('Inspect player',['RiveTest']),'player selection')
  }
  const pick=()=>a.click('Inspect player','SecondTest',1)
  await staff()
  a.menu.expect('Inspect player',['SecondTest',Buffer.from(issuer.replaceAll('-',''),'hex')])
  await deniedClicks(a.menu,expected)
  assert.equal(audits('command.inspect'),0)
  await a.click('Inspect player','Back',51)
  await a.click('Staff tools','Inspect',0)
  await pick()
  await a.message(issuer)
  assert.equal(audits('command.inspect'),1)
  await staff()
  b.command('vanish')
  await b.message('enabled')
  await pick()
  await a.message('Unknown player')
  await staff()
  a.menu.expect('Inspect player',['RiveTest'],['SecondTest'])
  await a.click('Inspect player','Search',47)
  await a.message('Enter up to 64 characters')
  a.command('chat>SecondTest')
  await until(()=>a.menu.matches('Inspect player',['No entries to display']),'hidden search')
  await a.click('Inspect player','Cancel',49)
  b.command('vanish')
  await b.message('disabled')
  await staff()
  b.leave()
  await pause(500)
  b=await join(accounts[1].name)
  await pick()
  await a.message('Unknown player')
  assert.equal(audits('command.inspect'),1)
  await staff()
  await permission(reviewer,'command.inspect',false)
  await pause(900)
  await pick()
  await a.message('Access denied')
  assert.equal(audits('command.inspect'),1)
  await permission(reviewer,'command.inspect')
  await pause(900)
  await staff()
  await a.click('Inspect player','Search',47)
  await a.message('Enter up to 64 characters')
  a.command('staffmode')
  await a.message('Returned to your pre-duty location')
  a.command('chat>SecondTest')
  await a.message('Access denied')
  a.menu.closed()
  assert.equal(audits('command.inspect'),1)
  assert.equal(await inventory('after leaving duty'),expected)
  console.log('Profile heads, return, inspection, visibility, reconnect, permission and duty checks passed')
  await pause(5000)
  await permissions(a,b,audits)
  await pause(6000)
  await guardPrompts(a,b,audits)
  await pause(6500)
  await profiles(a,b,audits)
  a.command('permission menu user SecondTest')
  await until(()=>a.menu.matches('Direct permissions',[issuer]),'offline user permissions')
  await a.click('Direct permissions','Cancel',49)
  assert.equal(await inventory('after normal actions'),expected)
  a.leave()
  await until(()=>!one('SELECT 1 FROM player_sessions WHERE player=? AND ended IS NULL',reviewer),'reviewer logout')
  const reviewerClient=await join(accounts[0].name)
  assert.equal(await inventory('after reconnect'),expected)
  console.log('Server inventory and empty cursor verified through denied clicks, normal actions, duty exit and reconnect')
  const observer=await join(accounts[1].name)
  await interruptions(reviewerClient,observer,expected)
  await pause(9500)
  await profileHistory(reviewerClient,observer)
  assert.equal(await inventory('after profile history'),expected)
}

async function interruptions(a,b,expected) {
  const reads=()=>one("SELECT COUNT(*) AS n FROM audit_logs WHERE action_name='read.profile'").n
  // Reserve the SQLite writer without changing data. SELECT can still complete, but the
  // plugin must wait for its audit INSERT before it can display another account.
  const lock=new DatabaseSync(dir+'/plugins/RiveCore/core.db',{timeout:1800})
  try {
    for (const action of ['dismiss','cancel','replace']) {
      const before=reads()
      lock.exec('BEGIN IMMEDIATE')
      let opens
      try {
        a.command('profile --menu SecondTest')
        await until(()=>a.menu.matches('Player profile',['Loading']),'blocked profile audit',2000)
        if (action==='dismiss') a.menu.dismiss()
        else if (action==='cancel') await a.click('Player profile','Cancel',49)
        else {
          a.command('permission menu')
          await until(()=>a.menu.matches('Permissions',['Group permissions']),'replacement inventory',2000)
        }
        assert.equal(reads(),before)
        opens=a.menu.openCount()
      } finally {
        lock.exec('ROLLBACK')
      }
      await until(()=>reads()===before+1,'audit committed after '+action)
      // A following local profile read passes through the same worker and main-thread queue.
      a.command('profile')
      await a.message(reviewer)
      assert.equal(a.menu.openCount(),opens,'stale inventory after '+action)
      if (action==='replace') await a.click('Permissions','Cancel',49)
      a.menu.closed()
    }
  } finally {lock.close()}
  assert.equal(await inventory('after interrupted reads'),expected)
  console.log('Closing, cancelling and replacing a delayed audited profile passed')

  const browse=async()=>{
    a.command('permission menu')
    await a.click('Permissions','Player permissions',0)
    await until(()=>a.menu.matches('Player permissions',['SecondTest']),'visible player list')
  }
  const freeze=async()=>{
    consoleCommand('freeze RiveTest')
    await a.message('Movement frozen')
    a.menu.closed()
  }
  const thaw=async()=>{
    consoleCommand('unfreeze RiveTest')
    await a.message('Movement restored')
  }
  await browse()
  await freeze()
  const opens=a.menu.openCount()
  await thaw()
  assert.equal(a.menu.openCount(),opens)
  await browse()
  await a.click('Player permissions','Search',47)
  await a.message('Enter up to 64 characters')
  await freeze()
  await thaw()
  const marker='interrupted-'+randomUUID()
  a.command('chat>'+marker)
  await a.message('Input cancelled')
  a.menu.closed()
  assert.equal(await inventory('after freeze and thaw'),expected)
  assert.ok(!b.received(marker),'interrupted input reached another client')
  console.log('Freeze closes the menu and prevents a stale or public search response after thaw')
}

async function permissions(a,b,audits) {
  const users='Player permissions',groups='Group permissions',rules='Direct permissions',check='Effective permission'
  const search=async(title,query)=>{
    await a.click(title,'Search',47)
    await a.message('Enter up to 64 characters')
    a.command('chat>'+query)
    await until(()=>a.menu.matches(title,['Back to all']),'filtered '+title)
  }
  const profile='rivecore.command.profile'
  await permission(reviewer,'permission.manage')
  consoleCommand('permission user '+issuer+' set '+profile+' false server=elsewhere')
  await until(()=>one('SELECT 1 FROM permission_rules WHERE owner_id=? AND context_key=? AND node=? AND allowed=0',
    issuer,'server=elsewhere',profile),'contextual permission')
  await pause(900)
  const before=audits('read.permission')
  a.command('permission menu')
  await a.click('Permissions',users,0)
  await a.click(users,'SecondTest',1)
  await search(rules,'elsewhere')
  a.menu.expect(rules,[profile,'Deny','Permanent',issuer,'server=elsewhere'],['rivecore.staff.vanish'])
  await a.click(rules,profile,0)
  await until(()=>a.menu.matches(check,[profile,'Allow']),'effective default rule')
  a.menu.expect(check,[issuer,'default','server=local,world=world'],['elsewhere','Deny'])
  assert.equal(audits('read.permission'),before+2)
  await a.click(check,'Back',51)
  await a.click(rules,'Back to all',51)
  await a.click(rules,'rivecore.staff.vanish',51)
  await a.click(users,'Back',51)
  await a.click('Permissions',groups,1)
  await search(groups,'default')
  await a.click(groups,'default',0)
  await a.click(rules,profile,3)
  await a.click(users,'SecondTest',1)
  await until(()=>a.menu.matches(check,[profile,'default','Allow']),'group rule checked on player')
  await a.click(check,'Cancel',49)
  a.command('permission menu user SecondTest')
  await until(()=>a.menu.matches(rules,[issuer]),'direct command')
  b.command('vanish')
  await b.message('enabled')
  await a.click(rules,'Search',47)
  await a.message('Unknown player')
  a.menu.closed()
  b.command('vanish')
  await b.message('disabled')
  a.command('permission menu')
  await a.click('Permissions',check,2)
  await a.click(users,'SecondTest',1)
  await a.message('Enter an exact permission')
  const count=audits('read.permission')
  b.command('vanish')
  await b.message('enabled')
  a.command('chat>'+profile)
  await a.message('Unknown player')
  b.command('vanish')
  await b.message('disabled')
  a.command('permission menu')
  await a.click('Permissions',check,2)
  await a.click(users,'SecondTest',1)
  await a.message('Enter an exact permission')
  await permission(reviewer,'permission.manage',false)
  await pause(950)
  a.command('chat>'+profile)
  await a.message('Access denied')
  a.menu.closed()
  assert.equal(audits('read.permission'),count)
  await permission(reviewer,'permission.manage')
  console.log('Direct rules, filtering, effective contexts, groups, audits, vanish and revoked input passed')
}

async function guardPrompts(a,b,audits) {
  const target=randomUUID()
  const reason='delay=1d reviewed reason'
  const warning='-s reviewed warning'
  for (const node of ['grant.manage','grant.assign.vip','punishment.punish','rank.manage'])
    await permission(reviewer,node)
  await permission(issuer,'punishment.appeal.review')
  await pause(900)

  a.command('rank editor')
  await a.click('Ranks','Create rank',0)
  await a.message('Enter a value')
  await permission(reviewer,'rank.manage',false)
  await pause(900)
  a.command('chat>discardedrank')
  await a.message('Access denied')
  a.menu.closed()
  assert.equal(one("SELECT 1 FROM ranks WHERE id='discardedrank'"),undefined)

  async function grant() {
    a.command('grant '+target)
    await a.click('Grant rank','vip',0)
    await a.click('Choose duration','30m',0)
    await a.message('Enter a reason')
    a.command('chat>'+reason)
    await until(()=>a.menu.matches('Confirm',[target,reason,'vip','local']),'grant preview')
  }
  const saved=()=>one('SELECT * FROM rank_grants WHERE player=?',target)
  await grant()
  await permission(reviewer,'grant.assign.vip',false)
  await pause(900)
  await a.click('Confirm',reason,0)
  await a.message('Access denied')
  assert.equal(saved(),undefined)
  await permission(reviewer,'grant.assign.vip')
  await pause(900)
  await grant()
  await a.click('Confirm',reason,0)
  const row=await until(saved,'grant commit')
  assert.equal(row.reason,reason)
  assert.equal(row.scope,'local')
  assert.equal(row.rank_id,'vip')
  assert.ok(row.starts<=row.created)
  assert.equal(row.ends-row.starts,1800000)

  async function warn() {
    a.command('punish '+target)
    await a.click('Apply punishment','warn',0)
    await a.message('Enter a reason')
    a.command('chat>'+warning)
    await until(()=>a.menu.matches('Confirm',[target,warning]),'warning preview')
  }
  const record=()=>one('SELECT * FROM punishments WHERE player=?',target)
  await warn()
  await permission(reviewer,'punishment.warn',false)
  await pause(900)
  await a.click('Confirm',warning,0)
  await a.message('Access denied')
  assert.equal(record(),undefined)
  await permission(reviewer,'punishment.warn')
  await pause(900)
  await warn()
  await a.click('Confirm',warning,0)
  const item=await until(record,'warning commit')
  assert.equal(item.reason,warning)
  assert.equal(item.silent_flag,0)
  assert.equal(item.issuer,reviewer)
  console.log('Rank prompt revocation, grant and punishment rechecks and literal reasons passed')

  const appeal=()=>one('SELECT * FROM punishment_appeals WHERE punishment=?',item.id)
  consoleCommand('appeal '+item.id+' synthetic challenge')
  await until(()=>appeal()?.decision==='PENDING','second appeal')
  b.command('appeals')
  await b.click('Pending appeals',item.id,0)
  await b.click('Review appeal','Deny appeal',1)
  await b.message('Enter a response')
  b.command('chat>denied after review')
  await b.click('Confirm','denied after review',0)
  await b.message('Recorded decision')
  assert.equal(appeal().decision,'DENIED')
  assert.equal(appeal().reviewed_by,issuer)
  assert.equal(appeal().resolution,'denied after review')
  assert.equal(record().revoked_at,0)
  assert.equal(audits('appeal.deny'),1)
  console.log('Appeal denial recorded without revoking the warning')
}

const serviceLog=()=>readFileSync(dir+'/server.log','utf8')
const logged=text=>serviceLog().includes('[RiveServiceCheck] '+text)
async function grantServiceRank(rank,id=reviewer) {
  consoleCommand('ogrant '+id+' '+rank+' permanent scope=local fixture')
  await until(()=>one('SELECT 1 FROM rank_grants WHERE player=? AND rank_id=?',id,rank),rank+' grant')
}

async function checkAttachments() {
  await until(()=>logged('Discovered all 13 services'),'service registration')
  const metadata=(rank,key)=>one('SELECT meta_value FROM rank_metadata WHERE rank_id=? AND meta_key=?',rank,key)?.meta_value
  consoleCommand('rank sethidden moderator true')
  await until(()=>metadata('moderator','hidden')==='true','hide moderator rank')
  consoleCommand('rank setdisplay vip Founding Member')
  await until(()=>metadata('vip','display_name')==='Founding Member','public VIP display')
  await grantServiceRank('vip')
  await grantServiceRank('moderator')
  await grantServiceRank('moderator',issuer)
  await grantServiceRank('vip','fa445202-7ae6-3f25-bde7-f95b62a28cb8')
  const blocked='rivecheck.case.blocked'
  const worldRule=db.prepare('SELECT allowed,expires FROM permission_rules WHERE owner_id=? AND node=? AND context_key=?')
  worldRule.setReadBigInts(true)
  consoleCommand('permission group moderator set '+blocked+' false world=world')
  await until(()=>worldRule.get('moderator',blocked,'world=world')?.allowed===0n,'world denial')
  consoleCommand('permission user '+issuer+' set '+blocked+' true world=world')
  await until(()=>worldRule.get(issuer,blocked,'world=world')?.allowed===1n,'peer world override')
  const player=await join(accounts[0].name)
  const peerState=expected=>until(()=>{
    const events=Array.from(serviceLog().matchAll(/\[RiveServiceCheck\] Peer state (offline|[01]{2})/g))
    return events.at(-1)?.[1]===expected
  },'peer permission state '+expected)
  const expected=[]
  async function state(next) {
    expected.push(next)
    await until(()=>{
      const seen=Array.from(serviceLog().matchAll(/\[RiveServiceCheck\] Attachment state ([01]{2})/g),m=>m[1])
      assert.deepEqual(seen,expected.slice(0,seen.length),'unexpected Paper permission state')
      return seen.length===expected.length
    },'Paper permission states '+expected.join(', '),10000)
  }
  await state('00')
  const peer=await join(accounts[1].name)
  await peerState('01')
  consoleCommand('permission group moderator set rivecheck.case.* true server=local')
  await state('10')
  await peerState('11')
  consoleCommand('permission user '+issuer+' set rivecheck.case.visible false world=world')
  await peerState('01')
  peer.leave()
  await peerState('offline')
  await join(accounts[1].name)
  await peerState('01')
  consoleCommand('permission user '+issuer+' unset rivecheck.case.visible world=world')
  await peerState('11')
  consoleCommand('permission user '+reviewer+' settemp '+blocked+' true 4s world=world')
  await state('11')
  const expiry=worldRule.get(reviewer,blocked,'world=world').expires
  assert.ok(expiry>Date.now(),'temporary rule should still be active')
  await state('10')
  assert.ok(Date.now()>=expiry,'temporary override ended early')
  consoleCommand('permission group moderator unset rivecheck.case.* server=local')
  await state('00')
  await peerState('01')
  await until(()=>logged('Hidden rank presentation passed'),'public placeholders show only the visible VIP rank',22000)
  await until(()=>logged('Rank API online and offline passed'),'ServicesManager online and offline rank lookup')
  player.leave()
  await until(()=>logged('Rank API after disconnect passed'),'cached rank after player disconnect')
  await until(()=>logged('Attachment transitions passed'),'all permission transitions through disconnect')
  console.log('Registered wildcard, independent account overrides, reconnect, expiry, removal and hidden rank presentation passed')
}

async function checkPlaceholders() {
  await until(()=>logged('Discovered all 13 services'),'service registration')
  await grantServiceRank('vip')
  // Old nodes for overridden or disabled commands must not grant access.
  for (const node of ['command.balance.others','command.profile.others','command.seen.others','command.reports',
      'test.playtime.others','test.history']) await permission(issuer,node)
  await join(accounts[1].name)
  await join(accounts[0].name)
  await until(()=>logged('Service reads and callback passed'),'service reads and asynchronous callback',12000)
  await until(()=>logged('Placeholder visibility passed'),'private placeholder permission checks',23000)
  console.log('All 13 services, public and relational placeholders, custom nodes and disabled commands passed')
}

async function checkSocialSpy() {
  const observer=accounts[2]
  for (const id of [reviewer,issuer]) {
    await permission(id,'command.msg')
    await permission(id,'command.reply')
  }
  await permission(issuer,'staff.vanish')
  await permission(reviewer,'staff.vanish.see')
  await permission(observer.uuid,'test.monitor')
  await permission(observer.uuid,'command.socialspy')
  const first=await join(accounts[0].name)
  const second=await join(accounts[1].name)
  const spy=await join(observer.name)
  async function send(sender,recipient,command,body,expected) {
    sender.command(command+' '+body)
    await sender.message(body)
    await recipient.message(body)
    // The marker follows any monitored copy on the same connection.
    const marker=randomUUID()
    server.stdin.write('minecraft:tellraw '+observer.name+' '+JSON.stringify({text:marker})+'\n')
    await until(()=>spy.received(marker),'observer marker')
    assert.equal(spy.received(body),expected,'monitored copy of '+body)
  }
  spy.command('socialspy')
  await spy.message('enabled')
  await send(first,second,'msg SecondTest','visible message',true)
  second.command('vanish')
  await second.message('enabled')
  await send(first,second,'reply','hidden recipient',false)
  await send(second,first,'reply','hidden sender',false)
  await permission(observer.uuid,'staff.vanish.see')
  await pause(900)
  await send(second,first,'msg RiveTest','authorized visibility',true)
  second.command('vanish')
  await second.message('disabled')
  await permission(observer.uuid,'test.monitor',false)
  await pause(900)
  await send(first,second,'reply','revoked monitor',false)
  await permission(observer.uuid,'command.socialspy',false)
  await permission(observer.uuid,'test.monitor')
  await pause(900)
  await send(first,second,'reply','before new opt in',false)
  spy.command('socialspy')
  await spy.message('enabled')
  await send(first,second,'reply','configured permission',true)
  spy.command('socialspy')
  await spy.message('disabled')
  await send(first,second,'reply','monitor disabled',false)
  console.log('Private message and reply visibility, monitoring permission override, revocation and opt-in passed')
}

async function checkDutyTime() {
  consoleCommand('ogrant '+reviewer+' moderator permanent scope=local fixture')
  await until(()=>one('SELECT 1 FROM rank_grants WHERE player=?',reviewer),'note author grant')
  for (const node of ['command.staffinfo','command.staffstats','command.notes','command.staffnotes']) await permission(reviewer,node)
  for (const node of ['staff.mode','staff.vanish','command.inspect']) await permission(issuer,node)
  const viewer=await join(accounts[0].name)
  const staff=await join(accounts[1].name)
  const session=()=>one('SELECT id,started,ended,return_pending FROM staff_sessions WHERE player=? ORDER BY started DESC LIMIT 1',issuer)
  async function stats(command,live) {
    const current=session(),before=Date.now()
    viewer.command(command+' SecondTest')
    const line=await viewer.message('Time on duty')
    const after=Date.now()
    const elapsed=durationMillis(line)
    assert.ok(Number.isSafeInteger(elapsed))
    assert.match(line,/Reports: 0\n/)
    assert.match(line,/Punishments: 0$/)
    if (current) assert.ok(!line.includes(current.id))
    if (live) {
      assert.equal(current.ended,0)
      const measured=current.started+elapsed
      assert.ok(measured>=before-50 && measured<=after+50,'expected exactly one live duty interval, got '+elapsed+' ms')
    } else assert.equal(elapsed,current?.ended?current.ended-current.started:0)
  }

  for (const command of ['staffinfo','staffstats']) {
    for (const args of ['',' SecondTest extra words']) {
      viewer.command(command+args)
      const usage=await viewer.message('Usage: /')
      assert.ok(usage.includes(command+' <player>') && !usage.includes('[note]'))
    }
  }
  assert.equal(one('SELECT COUNT(*) AS n FROM staff_notes').n,0)
  await stats('staffstats',false)
  staff.command('staff')
  await until(()=>staff.menu.matches('Staff tools',['Inspect']),'duty entry')
  staff.menu.dismiss()
  await pause(500)
  await stats('staffstats',true)
  staff.command('vanish')
  await staff.message('enabled')
  await stats('staffinfo',false)
  staff.command('vanish')
  await staff.message('disabled')
  await stats('staffinfo',true)
  staff.command('staffmode')
  await staff.message('Returned to your pre-duty location')
  await until(()=>session()?.return_pending===0,'duty exit recorded')
  assert.ok(session().ended>session().started)
  await stats('staffstats',false)
  const audit=one("SELECT COUNT(*) AS n FROM audit_logs WHERE actor=? AND subject_id=? AND action_name IN ('read.staffinfo','read.staffstats') AND old_value='' AND new_value='' AND reason=''",reviewer,issuer)
  assert.equal(audit.n,5)
  // Keep this separate command burst within Paper's normal rate limit.
  await pause(4000)
  for (const [write,read] of [['notes','staffnotes'],['staffnotes','notes']]) {
    const note='Follow up on '+write+' <gold>test'
    viewer.command(write+' SecondTest '+note)
    await viewer.message('Added a staff note')
    assert.equal(one('SELECT COUNT(*) AS n FROM staff_notes WHERE issuer=? AND target=? AND body=?',reviewer,issuer,note).n,1)
    viewer.command(read+' '+issuer)
    await viewer.message(note)
  }
  console.log('Staff usage, shared notes, live duty, hidden staff, closed duty and metadata-only read audits passed')
}

async function checkSettings() {
  await permission(reviewer,'command.settings')
  await permission(issuer,'command.settings')
  let a=await join(accounts[0].name)
  const b=await join(accounts[1].name)
  const value=(player,key)=>one('SELECT setting_value FROM player_settings WHERE player=? AND setting=?',player,key)?.setting_value
  const saved=async(client,command)=>{
    client.command(command)
    await client.message('Updated ')
  }
  const delayed=async(...commands)=>{
    const lock=new DatabaseSync(dir+'/plugins/RiveCore/core.db',{timeout:1800})
    try {
      lock.exec('BEGIN IMMEDIATE')
      for (const command of commands) a.command(command)
      // Invalid input replies synchronously, proving Paper received the burst before releasing the writer.
      a.command('settings sidebar invalid')
      await a.message('Usage: /')
    } finally {lock.close()}
    await until(()=>a.count('Updated ')===commands.length,'all queued preferences committed')
  }

  assert.equal(value(reviewer,'sidebar'),undefined)
  await delayed('settings','settings sidebar')
  assert.equal(value(reviewer,'sidebar'),'true','two toggles must restore the default')
  await delayed('settings sidebar on','settings sidebar off','settings sidebar')
  assert.equal(value(reviewer,'sidebar'),'true','explicit values and toggles must commit in order')
  // Space independent bursts so the fixture respects Paper's normal command spam limiter.
  await pause(4000)
  await delayed('settings tablist off','settings nametags','settings below-name off')
  for (const key of ['tablist','nametags','below-name']) assert.equal(value(reviewer,key),'false')
  assert.equal(value(issuer,'sidebar'),undefined)
  await saved(b,'settings sidebar off')
  assert.equal(value(issuer,'sidebar'),'false')
  assert.equal(value(reviewer,'sidebar'),'true')
  a.leave()
  await until(()=>!one('SELECT 1 FROM player_sessions WHERE player=? AND ended IS NULL',reviewer),'settings logout')
  a=await join(accounts[0].name)
  await saved(a,'settings tablist')
  assert.equal(value(reviewer,'tablist'),'true')
  assert.equal(value(reviewer,'nametags'),'false')
  assert.equal(value(issuer,'sidebar'),'false')
  // A second writer changes the saved value while the original connection still caches false.
  const other=new DatabaseSync(dir+'/plugins/RiveCore/core.db',{timeout:1800})
  try {
    const result=other.prepare("UPDATE player_settings SET setting_value='true' WHERE player=? AND setting='nametags'").run(reviewer)
    assert.equal(result.changes,1)
  } finally {other.close()}
  await saved(a,'settings nametags')
  assert.equal(value(reviewer,'nametags'),'false','toggle must use the committed row')
  console.log('Delayed toggles, explicit ordering, isolation, reconnect and a second writer passed')
}

async function checkPlaytime() {
  await permission(issuer,'staff.vanish')
  const viewer=await join(accounts[0].name)
  let player=await join(accounts[1].name)
  const active=()=>one('SELECT id,started FROM player_sessions WHERE player=? AND ended IS NULL',issuer)
  const credited=()=>one('SELECT played FROM players WHERE id=?',issuer).played
  const reads=actor=>one("SELECT COUNT(*) AS n FROM audit_logs WHERE actor=? AND subject_id=? AND action_name='read.playtime'",
    actor,issuer).n
  async function measure(client,command) {
    const played=credited(),current=active(),before=Date.now()
    client.command(command)
    const line=await client.message('Playtime for')
    const after=Date.now()
    const total=durationMillis(line)
    if (current) {
      const sample=current.started+total-played
      assert.ok(sample>=before-50 && sample<=after+50,
        'expected credited time plus exactly one current session, got '+total+' ms with '+played+' ms credited')
    } else assert.equal(total,played)
    assert.equal(credited(),played,'reading time cannot credit a session')
  }
  async function logout() {
    const {id,started}=active(),previous=credited()
    player.leave()
    const ended=await until(()=>one('SELECT ended FROM player_sessions WHERE id=?',id)?.ended,'playtime logout')
    assert.equal(credited(),previous+ended-started)
  }

  const first=await until(active,'first active session')
  await measure(player,'playtime')
  assert.equal(reads(issuer),0)
  viewer.command('playtime SecondTest')
  await viewer.message('Access denied')
  assert.equal(reads(reviewer),0)
  await permission(reviewer,'command.playtime.others')
  await pause(900)
  await measure(viewer,'playtime SecondTest')
  assert.equal(reads(reviewer),1)
  player.command('vanish')
  await player.message('enabled')
  viewer.command('playtime '+issuer)
  await viewer.message('Unknown player')
  player.command('vanish')
  await player.message('disabled')
  await logout()
  await measure(viewer,'playtime '+issuer)
  player=await join(accounts[1].name)
  assert.notEqual((await until(active,'second active session')).id,first.id)
  await measure(player,'playtime')
  await measure(viewer,'playtime SecondTest')
  await logout()
  await measure(viewer,'playtime SecondTest')
  const count=reads(reviewer)
  await permission(reviewer,'command.playtime.others',false)
  await pause(900)
  viewer.command('playtime '+issuer)
  await viewer.message('Access denied')
  assert.equal(reads(reviewer),count)
  console.log('Playtime passed for self, other, vanish, audit, offline totals, reconnect and revoked access')
}

async function gameTicks() {
  let response=''
  function collect(chunk) { response=(response+chunk).slice(-8192) }
  server.stdout.on('data',collect)
  try {
    server.stdin.write('minecraft:time query gametime\n')
    return Number(await until(()=>stripVTControlCharacters(response).match(/The (?:game )?time is (\d+)/)?.[1],'game ticks'))
  } finally {server.stdout.off('data',collect)}
}

async function checkRetention() {
  await permission(reviewer,'command.profile')
  const a=await join(accounts[0].name)
  const active=()=>one('SELECT id FROM player_sessions WHERE player=? AND ended IS NULL',reviewer)?.id
  const token=await until(active,'open session')
  const profile=()=>one('SELECT * FROM players WHERE id=?',reviewer)
  const original=profile()
  const now=Date.now(),day=86400000
  const old=randomUUID(),recent=randomUUID()
  const fixture=new DatabaseSync(dir+'/plugins/RiveCore/core.db',{timeout:1800})
  try {
    fixture.prepare('INSERT INTO username_history VALUES (?,?,?)').run(reviewer,'OldAlias',now-1.5*day)
    const add=fixture.prepare('INSERT INTO player_sessions VALUES (?,?,?,?,?)')
    add.run(old,reviewer,'oldserver',now-4*day,now-3*day)
    add.run(recent,reviewer,'recentserver',now-3*day,now-1.5*day)
  } finally {fixture.close()}
  const expiredName=()=>one('SELECT 1 FROM username_history WHERE player=? AND username=?',reviewer,'OldAlias')
  const session=id=>one('SELECT 1 FROM player_sessions WHERE id=?',id)
  if (disableProfiles) {
    const target=await gameTicks()+1250
    const deadline=Date.now()+100000
    await pause(63000)
    while (await gameTicks()<target) {
      assert.ok(Date.now()<deadline,'expected a full maintenance interval')
      await pause(2000)
    }
    assert.ok(expiredName() && session(old) && session(recent))
    assert.equal(active(),token)
    console.log('Disabled profiles module preserved all history through a full cleanup interval')
    return
  }
  a.command('profile --menu')
  await a.click('Player profile','Name history',45)
  await until(()=>a.menu.matches('Name history',['RiveTest']),'retained names')
  a.menu.expect('Name history',[],['OldAlias'])
  await a.click('Name history','Back',51)
  await a.click('Player profile','Session history',53)
  await until(()=>a.menu.matches('Session history',['recentserver']),'retained sessions')
  a.menu.expect('Session history',[],['oldserver',token])
  assert.ok(expiredName() && session(old),'check visibility before the first scheduled sweep')
  await until(()=>!expiredName() && !session(old),'scheduled profile retention',90000)
  assert.ok(session(recent))
  assert.equal(active(),token)
  assert.deepEqual(profile(),original)
  a.leave()
  await until(()=>!active(),'logout after sweep')
  assert.ok(session(token))
  console.log('Profile windows, pre-cleanup filtering, scheduled cleanup, current profile and logout passed')
}

async function profileHistory(a,b) {
  const profile='Player profile',names='Name history',sessions='Session history'
  const count=action=>one('SELECT COUNT(*) AS n FROM audit_logs WHERE actor=? AND subject_id=? AND action_name=?',
    reviewer,issuer,'read.profile-'+action).n
  a.command('profile --menu SecondTest')
  await until(()=>a.menu.matches(profile,[issuer]),'other account')
  a.menu.expect(profile,[],[names,sessions])
  await permission(reviewer,'command.profile.names.others')
  await pause(900)
  a.menu.click(47)
  await until(()=>a.menu.matches(profile,[issuer,names]),'name history permission')
  a.menu.expect(profile,[],[sessions])
  await a.click(profile,names,45)
  await until(()=>a.menu.matches(names,['Recorded','SecondTest']),'other account names')
  assert.equal(count('names'),1)
  b.command('vanish')
  await b.message('enabled')
  await a.click(names,'Search',47)
  await a.message('Unknown player')
  a.menu.closed()
  b.leave()
  await until(()=>!one('SELECT 1 FROM player_sessions WHERE player=? AND ended IS NULL',issuer),'completed sessions')
  const token=one('SELECT id FROM player_sessions WHERE player=? ORDER BY started DESC LIMIT 1',issuer).id
  await permission(reviewer,'command.profile.names.others',false)
  await permission(reviewer,'command.profile.sessions.others')
  await pause(900)
  a.command('profile --menu SecondTest')
  await until(()=>a.menu.matches(profile,['Not on this server',sessions]),'offline session permission')
  a.menu.expect(profile,[],[names])
  await a.click(profile,sessions,53)
  await until(()=>a.menu.matches(sessions,['Joined','Left','Duration']),'completed session details')
  a.menu.expect(sessions,['SecondTest','local'],[token,issuer,reviewer,'RiveTest'])
  assert.equal(count('sessions'),1)
  await a.click(sessions,'Search',47)
  await a.message('Enter up to 64 characters')
  a.command('chat>LOCAL')
  await a.click(sessions,'Back to all',51)
  await a.click(sessions,'Search',47)
  await a.message('Enter up to 64 characters')
  await permission(reviewer,'command.profile.sessions.others',false)
  await pause(900)
  a.command('chat>local')
  await a.message('Access denied')
  a.menu.closed()
  assert.equal(count('sessions'),1)
  console.log('Separate profile history grants, audit subjects, vanish, offline sessions, filtering and revocation passed')
}

async function profiles(a,b,audits) {
  const title='Player profile'
  const shown=async(id,online=true)=>{
    await until(()=>a.menu.matches(title,[id]),'profile '+id)
    a.menu.expect(title,['First join','Last recorded activity','Refresh','Playtime',
      ...(online?['Current session','Online on local']:['Completed sessions','Not on this server'])],
      online?['Completed sessions']:['Current session','Online on local'])
  }
  a.command('profile')
  await a.message(reviewer)
  a.command('profile --menu SecondTest')
  await a.message('Access denied')
  a.command('profile --menu')
  await shown(reviewer)
  a.menu.expect(title,['RiveTest','Name history','Session history'],['Browse players'])
  await a.click(title,'Name history',45)
  await a.click('Name history','RiveTest',51)
  await shown(reviewer)
  await a.click(title,'Session history',53)
  await a.click('Session history','No entries to display',51)
  await shown(reviewer)
  assert.equal(audits('read.profile-names'),0)
  assert.equal(audits('read.profile-sessions'),0)
  assert.equal(audits('read.profile'),0)
  await a.click(title,'Cancel',49)
  await permission(reviewer,'command.profile.others')
  await pause(900)
  a.command('playerinfo --menu')
  await a.click(title,'Browse players',51)
  await a.click('Browse players','Back',51)
  await shown(reviewer)
  await a.click(title,'Browse players',51)
  await a.click('Browse players','SecondTest',1)
  await shown(issuer)
  assert.equal(audits('read.profile'),1)
  b.command('vanish')
  await b.message('enabled')
  await a.click(title,'Refresh',47)
  await a.message('Unknown player')
  a.menu.closed()
  b.command('vanish')
  await b.message('disabled')
  a.command('userinfo --menu '+issuer)
  await shown(issuer)
  const before=audits('read.profile')
  await permission(reviewer,'command.profile.others',false)
  await pause(900)
  await a.click(title,'Refresh',47)
  await a.message('Access denied')
  a.menu.closed()
  assert.equal(audits('read.profile'),before)
  await permission(reviewer,'command.profile.others')
  b.leave()
  await until(()=>!one('SELECT 1 FROM player_sessions WHERE player=? AND ended IS NULL',issuer),'logout recorded')
  await pause(900)
  a.command('profile --menu SecondTest')
  await shown(issuer,false)
  assert.equal(audits('read.profile'),before+1)
  await a.click(title,'Cancel',49)
  console.log('Profile text, aliases, self, browse, audit, vanish, revoked access and offline view passed')
}
try {
  await run()
} finally {
  clients.forEach(client=>client.close())
  db?.close()
  await stop()
}
