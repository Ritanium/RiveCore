// Private, whitelisted Paper fixture. Never copy the original world, server settings or database.
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {once} from 'node:events'
import fs from 'node:fs'
import path from 'node:path'

export const profileClientLimit=24

export function paperFixture(prefix,accounts,{proxyKey,retention=false,disableProfiles=false,customSpy=false,legacyMessages=false,serviceCheck}={}) {
  assert.ok(['decision','profile','setup'].includes(prefix))
  assert.ok([undefined,'placeholder-overrides','attachments','permission-load'].includes(serviceCheck))
  assert.ok(accounts.length>=1 && accounts.length<=(prefix==='profile'?profileClientLimit:3))
  assert.ok(!Object.keys(process.env).some(k=>k.startsWith('RIVE_TEST_')),
    'Clear test client overrides before running the isolated Paper fixture')
  const cache='.work/server'
  assert.match(fs.readFileSync(cache+'/eula.txt','utf8'),/^eula=true\s*$/m,'Use an already accepted private Paper fixture')
  const dir=fs.mkdtempSync('.work/'+prefix+'-')
  console.log('Private fixture',dir)
  for (const file of ['eula.txt','cache/mojang_26.4.1.jar']) {
    fs.mkdirSync(path.dirname(dir+'/'+file),{recursive:true})
    fs.copyFileSync(cache+'/'+file,dir+'/'+file)
  }
  fs.mkdirSync(dir+'/plugins')
  const plugin=prefix==='setup' && !proxyKey?'build/installation/paper/RiveCore.jar':'rive-paper/build/libs/RiveCore.jar'
  fs.copyFileSync(plugin,dir+'/plugins/RiveCore.jar')
  if (serviceCheck) fs.copyFileSync('rive-paper/build/fixtures/RiveServiceCheck.jar',dir+'/plugins/RiveServiceCheck.jar')
  if (legacyMessages) {
    fs.mkdirSync(dir+'/plugins/RiveCore/lang',{recursive:true})
    const original=fs.readFileSync('rive-paper/src/main/resources/lang/previous.yml','utf8')
    fs.writeFileSync(dir+'/plugins/RiveCore/lang/en_US.yml',original+"\nversion-info: '<green>Local <gold><value>'\n")
  }
  const withPlaceholders=serviceCheck==='placeholder-overrides' || serviceCheck==='attachments'
  if (withPlaceholders) fs.copyFileSync('.work/PlaceholderAPI-2.12.3.jar',dir+'/plugins/PlaceholderAPI.jar')
  if (retention || customSpy || withPlaceholders) {
    fs.mkdirSync(dir+'/plugins/RiveCore',{recursive:true})
    let config=fs.readFileSync('rive-paper/src/main/resources/config.yml','utf8')
    if (retention) {
      assert.match(config,/^  name-retention-days: 0$/m)
      assert.match(config,/^  session-retention-days: 0$/m)
      config=config.replace('name-retention-days: 0','name-retention-days: 1')
        .replace('session-retention-days: 0','session-retention-days: 2')
    }
    if (serviceCheck==='placeholder-overrides') {
      assert.match(config,/^permissions: \{\}$/m)
      assert.match(config,/^disabled-commands: \[\]$/m)
      config=config.replace('permissions: {}','permissions: {profile: rivecore.test.profile, balance: rivecore.test.coins, playtime: rivecore.test.playtime, history: rivecore.test.history}')
        .replace('disabled-commands: []','disabled-commands: [seen, reports]')
      fs.writeFileSync(dir+'/plugins/RiveCore/placeholders.yml','version: 1\nprivate-relational: true\n')
    }
    if (customSpy) {
      assert.match(config,/^permissions: \{\}$/m)
      config=config.replace('permissions: {}','permissions: {socialspy: rivecore.test.monitor}')
    }
    fs.writeFileSync(dir+'/plugins/RiveCore/config.yml',config)
    if (withPlaceholders) {
      const modules=fs.readFileSync('rive-paper/src/main/resources/modules.yml','utf8')
      assert.match(modules,/^network: false$/m)
      fs.writeFileSync(dir+'/plugins/RiveCore/modules.yml',modules.replace('network: false','network: true'))
    } else if (disableProfiles) {
      const modules=fs.readFileSync('rive-paper/src/main/resources/modules.yml','utf8')
      assert.match(modules,/^profiles: true$/m)
      fs.writeFileSync(dir+'/plugins/RiveCore/modules.yml',modules.replace('profiles: true','profiles: false'))
    }
  }
  fs.writeFileSync(dir+'/whitelist.json',JSON.stringify(accounts))
  fs.writeFileSync(dir+'/server.properties',`server-ip=127.0.0.1
server-port=25584
online-mode=false
enforce-secure-profile=false
white-list=true
enforce-whitelist=true
enable-query=false
enable-rcon=false
management-server-enabled=false
network-compression-threshold=-1
level-type=minecraft:flat
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
generate-structures=false
difficulty=peaceful
view-distance=3
simulation-distance=3
spawn-protection=0
max-players=${accounts.length}
`)
  const env=Object.fromEntries(Object.entries(process.env).filter(([k])=>!k.startsWith('RIVE_')))
  if (proxyKey) env.RIVE_PROXY_PERMISSION_KEY=proxyKey
  if (serviceCheck) env.RIVE_TEST_SCENARIO=serviceCheck
  const log=fs.createWriteStream(dir+'/server.log')
  const server=spawn('java',['-Xmx1600m','-XX:ActiveProcessorCount=4','-jar',path.resolve('.work/paper.jar'),'--nogui'],{cwd:dir,env,windowsHide:true})
  const exited=once(server,'close')
  let ready=false,lookupFailed=false
  function inspect(chunk) {
    if (chunk.includes("Couldn't look up profile properties") || chunk.includes('MinecraftClientHttpException'))
      lookupFailed=true
  }
  server.stdout.on('data',inspect)
  server.stderr.on('data',inspect)
  server.stdout.pipe(log,{end:false})
  server.stderr.pipe(log,{end:false})
  let startup=''
  server.stdout.on('data',chunk=>{
    if (!ready) {
      startup=(startup+chunk).slice(-8192)
      ready=startup.includes('[RiveCore] RiveCore ready on local')
    }
  })
  async function stop() {
    if (server.exitCode===null && server.stdin.writable) server.stdin.end('stop\n')
    const timer=setTimeout(()=>server.kill(),30000)
    const [code]=await exited
    clearTimeout(timer)
    log.end()
    assert.equal(code,0,'Unexpected Paper exit')
    assert.ok(!lookupFailed,'Unexpected profile lookup failure. Check the private Paper log')
  }
  return {dir,server,ready:()=>ready,stop}
}
