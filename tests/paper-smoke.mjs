// Repeat the setup guide against the staged JAR on a disposable whitelisted server.
import {stripVTControlCharacters} from 'node:util'
import assert from 'node:assert/strict'
import {readFileSync,existsSync} from 'node:fs'
import {setTimeout as pause} from 'node:timers/promises'
import {connect} from './client.mjs'
import {paperFixture} from './paper-fixture.mjs'

const account={name:'RiveTest',uuid:'bb5f4590-d8e9-3b38-a12f-0947cf4bc540'}
const {dir,server,ready,stop}=paperFixture('setup',[account])
const log=()=>stripVTControlCharacters(readFileSync(dir+'/server.log','utf8'))
const consoleCommand=command=>server.stdin.write('rivecore:'+command+'\n')
async function until(check,description,timeout=6500) {
  const end=performance.now()+timeout
  while (!check()) {
    assert.equal(server.exitCode,null,'Paper stopped during '+description)
    if (performance.now()>end) throw Error('Waiting for '+description)
    await pause(80)
  }
}
let client
try {
  await until(ready,'Paper startup',120000)
  for (const file of ['core.db','config.yml','modules.yml','REFERENCE.md'])
    assert.ok(existsSync(dir+'/plugins/RiveCore/'+file),'Missing '+file)
  const before=log().length
  for (const command of ['version','status','diagnostics']) consoleCommand('rivecore '+command)
  await until(()=>{
    const lines=log().slice(before)
    return ['0.1.0-dev','Database workers','Permission refresh','Server: local','Schema: 23'].every(value=>lines.includes(value))
  },'console version, status and diagnostics')
  let joined=false
  const messages=[]
  client=connect(account.name,{joined:()=>{joined=true},message:text=>messages.push(text)})
  await until(()=>joined,'login',25000)
  client.command('rivecore:profile --menu')
  await until(()=>client.menu.matches('Player profile',[account.name,'Current session']),'player profile')
  client.menu.click(49)
  await until(()=>client.menu.isClosed(),'close profile')
  for (const action of ['set','unset']) {
    const offset=log().length
    consoleCommand('permission user '+account.uuid+' '+action+' rivecore.admin.status'+(action==='set'?' true':''))
    const feedback=action==='set'?'to use rivecore.admin.status.':'Removed permission rivecore.admin.status'
    await until(()=>log().slice(offset).includes(feedback),'console '+action)
    await pause(1200)
    messages.length=0
    client.command('rivecore:rivecore status')
    const expected=action==='set'?'Schema:':'Access denied'
    await until(()=>messages.some(line=>line.includes(expected)),'player status after '+action)
  }
  console.log('Paper setup, generated files, version, schema, diagnostics, profile, status grant and revocation passed')
} finally {
  client?.close()
  await stop()
}
