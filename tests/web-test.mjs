import {spawn,spawnSync} from 'node:child_process'
import {randomUUID} from 'node:crypto'
import path from 'node:path'
import fs from 'node:fs'
fs.mkdirSync('.work',{recursive:true})
const db=path.resolve('.work/web-smoke-'+randomUUID()+'.db')
const pass=randomUUID()
const ks=path.resolve('.work/'+randomUUID()+'.p12')
const key=spawnSync('keytool',['-genkeypair','-keystore',ks,'-storepass:env','RIVE_KEYSTORE_PASSWORD','-alias','test','-keyalg','RSA','-validity','2','-dname','CN=localhost','-ext','SAN=dns:localhost'],{env:{...process.env,RIVE_KEYSTORE_PASSWORD:pass},stdio:'inherit'})
if (key.status!==0) process.exit(1)
const cp='rive-web/build/install/rive-web/lib/*'
const env={...process.env,RIVE_KEYSTORE_PASSWORD:pass,RIVE_KEYSTORE:ks,RIVE_JDBC_URL:'jdbc:sqlite:'+db}
const web=spawn('java',['-cp',cp,'dev.rive.web.Web','--server.port=18443'],{env})
web.stdout.pipe(process.stdout)
web.stderr.pipe(process.stdout)
let started=false
process.exitCode=1
const browser=process.argv.includes('--browser')
const timer=setTimeout(()=>web.kill(),browser?120000:45000)
web.stdout.on('data',b=>{
  if(!started && b.toString().includes('Started Web')){
    started=true
    const result=spawnSync('java',['-Djavax.net.ssl.trustStore='+ks,'-cp',cp,'tests/WebSmoke.java'],{env,stdio:'inherit'})
    process.exitCode=result.status??1
    if (browser && !process.exitCode) {
      const ui=spawnSync(process.execPath,['rive-web/ui/tests/panel-browser.mjs'],{env,stdio:'inherit',timeout:90000})
      process.exitCode=ui.status??1
    }
    web.kill()
  }
})
web.on('exit',()=>{
  clearTimeout(timer)
  fs.rmSync(ks,{force:true})
  fs.rmSync(db,{force:true})
})
