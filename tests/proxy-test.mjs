// Requires the private loopback fixture and permissions in docs/Operations.md.
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {setTimeout as delay} from 'node:timers/promises'

function client(name,commands) {
  return new Promise((resolve,reject)=>{
    const child=spawn(process.execPath,['tests/client.mjs',name,...commands.map(cmd=>'rivecore:'+cmd)],
      {env:{...process.env,RIVE_TEST_PROXY:'1',RIVE_TEST_RESPAWN:'1'},windowsHide:true})
    let output=''
    child.stdout.on('data',data=>{output+=data})
    child.stderr.pipe(process.stderr)
    child.once('error',reject)
    child.once('close',code=>code===0?resolve(output):reject(Error(name+' exited with '+code)))
  })
}

const grouped=process.env.RIVE_TEST_GROUPS==='1'
const [staff,member]=await Promise.all([
  client('RiveTest',['list','glist','ping','list','list','ping',grouped?'send SecondTest #games':'send SecondTest survival','ping','list',
    'glist','staffchat StaffCheck','vanish','glist','find RiveTest','globalbroadcast BroadcastCheck',
    'glist','vanish','glist','list']),
  // Velocity limits repeated logins from the same address.
  delay(3800).then(()=>client('SecondTest',['list','ping','ping','ping','list','ping',
    'glist','request Transfer check','staffchat MemberCheck','glist','glist','glist','glist','glist',grouped?'server #games':'server lobby','list','glist']))
])
for (const log of [staff,member]) {
  for (const row of log.split('\n')) for (const name of ['RiveTest','SecondTest'])
    assert.ok(row.split(name+' @ ').length<=2,'Duplicate network player '+name)
}
assert.equal((member.match(/joined SecondTest/g)??[]).length,3,'Expected lobby, survival, lobby')
assert.match(member,/lobby +staffchat +RiveTest +StaffCheck/)
assert.match(staff,/survival +staffchat +SecondTest +MemberCheck/)
assert.match(member,/lobby +BroadcastCheck/)
assert.match(staff,/RiveTest[^\n]* @ lobby[^\n]*SecondTest[^\n]* @ survival/)
const hidden=member.split('\n').filter(line=>line.includes(' @ survival') && line.includes('SecondTest'))
assert.ok(hidden.some(line=>!line.includes('RiveTest')),'Vanished staff leaked in remote presence')
assert.match(member.slice(member.lastIndexOf('joined SecondTest')),/SecondTest[^\n]* @ lobby/)
const ticket=member.match(/Submitted ticket [^\n]*?([a-f0-9-]{36})/)?.[1]
assert.ok(ticket,'Use a fresh fixture without a pending help ticket or cooldown')
assert.ok(staff.includes('New ticket survival') && staff.includes(ticket),'Remote notification must identify the ticket')
console.log('Signed staff and player transfers, unique presence, vanish, Redis chat, broadcast and ticket ID passed')
