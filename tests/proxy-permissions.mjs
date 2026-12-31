// Only disposable loopback instances. No external credentials, worlds or proxy settings.
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {once} from 'node:events'
import {randomBytes} from 'node:crypto'
import {setTimeout as pause} from 'node:timers/promises'
import fs from 'node:fs'
import path from 'node:path'
import {paperFixture} from './paper-fixture.mjs'
import {connect} from './client.mjs'

const account={name:'RiveTest',uuid:'bb5f4590-d8e9-3b38-a12f-0947cf4bc540'}
const dir=fs.mkdtempSync('.work/proxy-permissions-')
const env=Object.fromEntries(Object.entries(process.env).filter(([key])=>!key.startsWith('RIVE_')))
env.RIVE_PROXY_PERMISSION_KEY=randomBytes(32).toString('hex')
fs.mkdirSync(dir+'/plugins/bStats',{recursive:true})
fs.writeFileSync(dir+'/plugins/bStats/config.txt','enabled=false\n')
fs.copyFileSync('rive-velocity/build/libs/RiveCore-Velocity.jar',dir+'/plugins/RiveCore-Velocity.jar')
fs.writeFileSync(dir+'/velocity.toml',`config-version = "2.9"
bind = "127.0.0.1:25585"
online-mode = false
force-key-authentication = false
player-info-forwarding-mode = "NONE"
[servers]
local = "127.0.0.1:25584"
try = ["local"]
[forced-hosts]
"localhost" = ["local"]
[advanced]
compression-threshold = -1
[query]
enabled = false
`)
const paper=paperFixture('setup',[account],{proxyKey:env.RIVE_PROXY_PERMISSION_KEY})
const proxy=spawn('java',['-Xmx512m','-jar',path.resolve('.work/velocity.jar')],{cwd:dir,env,windowsHide:true})
const closed=once(proxy,'close')
let log='',client,joined=false
const collect=b=>{log+=b;fs.appendFileSync(dir+'/server.log',b)}
proxy.stdout.on('data',collect)
proxy.stderr.on('data',collect)
const messages=[]
async function until(check,description,timeout=8000) {
  const end=Date.now()+timeout
  while(!check()) {
    if(proxy.exitCode!==null || paper.server.exitCode!==null || Date.now()>end)
      throw Error(description+' '+dir+' '+messages.slice(-4).join(' '))
    await pause(70)
  }
}
async function check(allow) {
  messages.length=0
  client.command('velocity info')
  await until(()=>messages.length>0,'Velocity reply')
  assert.equal(messages.some(m=>m.includes('Velocity') || m.includes('velocity.command.version')),allow,messages.join(' '))
}
async function rule(args,allow) {
  paper.server.stdin.write('rivecore:permission user '+account.uuid+' '+args+'\n')
  await pause(1400)
  await check(allow)
}
try {
  await until(()=>paper.ready() && log.includes('Done (') && log.includes('proxy permissions ready'),'startup',120000)
  process.env.RIVE_TEST_PROXY='1'
  client=connect(account.name,{joined:()=>{joined=true},message:m=>messages.push(m)})
  await until(()=>joined,'login',25000)
  await check(false)
  await rule('set velocity.command.* true server=local',true)
  await rule('set velocity.command.info false',false)
  await rule('unset velocity.command.info',true)
  await rule('unset velocity.command.* server=local',false)
  await rule('settemp velocity.command.info true 4s',true)
  await pause(4000)
  await check(false)
  console.log('Velocity checked initial denial, scoped wildcard, explicit deny, removal and timed expiry')
} finally {
  client?.close()
  if(proxy.stdin.writable) proxy.stdin.end('shutdown\n')
  const timer=setTimeout(()=>proxy.kill(),15000)
  await Promise.all([closed,paper.stop()])
  clearTimeout(timer)
}
