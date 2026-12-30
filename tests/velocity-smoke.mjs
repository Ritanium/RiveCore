// Private startup check with a fresh proxy directory, no public listeners and no backend connections.
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {randomBytes} from 'node:crypto'
import {once} from 'node:events'
import fs from 'node:fs'
import path from 'node:path'
import {stripVTControlCharacters} from 'node:util'

const dir=fs.mkdtempSync('.work/velocity-smoke-')
const secret=()=>randomBytes(32).toString('hex')
const env=Object.fromEntries(Object.entries(process.env).filter(([k])=>!k.startsWith('RIVE_')))
env.RIVE_TRANSFER_KEY=secret()
fs.mkdirSync(dir+'/plugins/bStats',{recursive:true})
fs.writeFileSync(dir+'/plugins/bStats/config.txt','enabled=false\n')
fs.writeFileSync(dir+'/forwarding.secret',secret(),{mode:0o600})
fs.copyFileSync('build/installation/velocity/RiveCore-Velocity.jar',dir+'/plugins/RiveCore-Velocity.jar')
fs.writeFileSync(dir+'/velocity.toml',`config-version = "2.9"
bind = "127.0.0.1:25585"
online-mode = true
player-info-forwarding-mode = "MODERN"
forwarding-secret-file = "forwarding.secret"
[servers]
lobby = "127.0.0.1:30066"
try = ["lobby"]
[forced-hosts]
"localhost" = ["lobby"]
[query]
enabled = false
`)
const proxy=spawn('java',['-Xmx512m','-jar',path.resolve('.work/velocity.jar')],{cwd:dir,env,windowsHide:true})
const timeout=setTimeout(()=>proxy.kill(),45000)
let log='',stopping=false
function collect(chunk) {
  log+=stripVTControlCharacters(chunk.toString())
  if (!stopping && log.includes('Done (')) {
    stopping=true
    proxy.stdin.end('shutdown\n')
  }
}
proxy.stdout.on('data',collect)
proxy.stderr.on('data',collect)
try {
  const [code]=await once(proxy,'close')
  assert.equal(code,0,'Velocity failed to stop normally')
  for (const marker of ['Loaded plugin rivecore','RiveCore transfer channel ready','Listening on /127.0.0.1:25585',
      'Closing endpoint /127.0.0.1:25585']) assert.ok(log.includes(marker),'Missing '+marker)
  assert.ok(!log.includes(' ERROR]'),'Velocity reported an error')
  console.log('Velocity loaded the packaged companion, registered transfers and closed the loopback listener')
} finally {
  clearTimeout(timeout)
  fs.writeFileSync(dir+'/server.log',log)
  console.log('Private fixture',dir)
}
