// Isolated modern-forwarding fixture only. Never print submitted values or client logs.
import assert from 'node:assert/strict'
import {spawnSync} from 'node:child_process'
import {setTimeout as delay} from 'node:timers/promises'

const {RIVE_TEST_FACTOR:first,RIVE_TEST_NEXT_FACTOR:next,RIVE_TEST_DENIED_FACTOR:blocked}=process.env
assert.ok(/^\d{6}$/.test(first) && [next,blocked].every(v=>/^[a-f0-9]{32}$/.test(v)) && next!==blocked,
  'Set a disposable current code and two different synthetic recovery codes')

function probe(factor,secondary,secondAddress,...commands) {
  const result=spawnSync(process.execPath,['tests/client.mjs','RiveTest',...commands.map(cmd=>'rivecore:'+cmd)],{
    env:{...process.env,RIVE_TEST_FACTOR:factor,RIVE_TEST_NEXT_FACTOR:secondary,RIVE_TEST_PROXY:'1',
        RIVE_TEST_RESPAWN:'1',RIVE_TEST_SECOND_SOURCE:secondAddress?'1':'0'},
    encoding:'utf8',windowsHide:true,timeout:27000
  })
  if (result.error) throw Error('Loopback client did not finish')
  const text=(result.stdout+result.stderr).replace(/[^ -~]+/g,' ')
  const prompts=(text.match(/factor prompt/g)??[]).length
  const joins=(text.match(/joined RiveTest/g)??[]).length
  const lobby=text.includes('RiveTest @ lobby'),survival=text.includes('RiveTest @ survival')
  const denied=text.includes('Access denied'),spent=text.includes('Verification failed or expired')
  console.log('Test observation', {prompts,joins,lobby,survival,denied,spent})
  return {prompts,joins,lobby,survival,denied,spent}
}
const ok=probe(first,next,false,'glist','server survival','glist','ping','glist')
assert.ok(ok.prompts===2 && ok.joins===2 && ok.lobby && ok.survival,'Expected separate verified backend admissions')
await delay(3800)
const replay=probe(next,'',false)
assert.ok(replay.spent && replay.prompts===1 && !replay.joins,'Spent recovery value must fail before joining')
await delay(3800)
const denied=probe(blocked,'',true)
assert.ok(denied.denied && !denied.prompts && !denied.joins,'Forwarded disallowed address must fail before the dialog')
console.log('Proxy login, second backend prompt, cross-backend recovery reuse refusal and forwarded address checks passed')
