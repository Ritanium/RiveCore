// Private loopback-only Velocity and two-backend fixture. See docs/Menus.md.
import assert from 'node:assert/strict'
import {setTimeout as pause} from 'node:timers/promises'
import {connect} from './client.mjs'

assert.ok(!Object.keys(process.env).some(key=>key.startsWith('RIVE_TEST_')),'Clear test overrides first')
process.env.RIVE_TEST_PROXY='1'
let connected=false,closed=false
const inbox=[]
const title='Select a server'
const {command,menu,playing,close}=connect('RiveTest',{
  message:value=>inbox.push(value),
  joined:()=>{connected=true},
  closed:()=>{closed=true}
})
async function until(check,description,ms=8000) {
  const end=Date.now()+ms
  do {
    assert.ok(!closed,'Unexpected proxy disconnect')
    if (check()) return
    await pause(75)
  } while (Date.now()<end)
  throw Error('Timed out waiting for '+description)
}
const received=text=>inbox.some(line=>line.includes(text))
async function backend(id) {
  inbox.length=0
  let next=Date.now()+1000
  await until(()=>{
    if (received('server='+id)) return true
    if (playing() && Date.now()>=next) {
      command('rivecore:rivecore status')
      next=Date.now()+1400
    }
  },'server '+id,12000)
  console.log('Verified backend',id)
}
async function open(host,details=false) {
  command('rivecore:server --menu')
  await until(()=>menu.matches(title,[host,'#games','Search']),'menu showing '+host)
  menu.expect(title,['Click to connect','least occupied',...(details?['Players ','TPS ']:[])],
    [host==='survival'?'lobby':'survival',...(details?[]:['Players ','TPS '])])
}
async function choose(slot) {
  inbox.length=0
  menu.click(slot)
  await until(()=>menu.isClosed(),'selection')
}
try {
  await until(()=>connected,'login',25000)
  await backend('lobby')
  command('rivecore:server')
  await until(()=>received('survival') && received('#games'),'text choices')
  await open('survival')
  await choose(47)
  await until(()=>received('Enter up to 64 characters'),'search prompt')
  command('chat>surv')
  await until(()=>menu.matches(title,['survival','Back to all']),'filtered direct destination')
  menu.expect(title,[],['#games'])
  await choose(0)
  await backend('survival')
  await open('lobby',true)
  await choose(1)
  await backend('lobby')
  await open('survival')
  if (process.argv.includes('--revoke')) {
    console.log('Revoke the server command now')
    await pause(12000)
    await choose(0)
    await until(()=>received('Access denied'),'revocation')
    await backend('lobby')
  } else await choose(49)
  console.log('Server choices, status privacy, search, direct and group transfers passed')
} finally {
  close()
}
