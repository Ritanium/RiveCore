// Optional companion to tests/web-test.mjs --browser. Uses a disposable database and browser context.
import assert from 'node:assert/strict'
import {spawnSync} from 'node:child_process'
import path from 'node:path'
import {chromium} from 'playwright-core'

const origin='https://localhost:18443'
const jdbc=process.env.RIVE_JDBC_URL??''
assert.ok(jdbc.startsWith('jdbc:sqlite:'+path.resolve('.work/web-smoke-')))
const browser=await chromium.launch({headless:true,executablePath:process.env.RIVE_CHROME,channel:process.env.RIVE_CHROME?undefined:'chrome'})
const errors=[]
function fixture(mode) {
  const result=spawnSync('java',['-cp','rive-web/build/install/rive-web/lib/*','tests/WebSmoke.java',mode],{encoding:'utf8'})
  if (result.error) throw result.error
  if (result.status!==0) {
    // stdout contains sign-in links. Report exception classes and locations only.
    const causes=Array.from(result.stderr.matchAll(/^(?:Exception in thread "main" |Caused by: )([\w.$]+)/gm),m=>m[1])
    const line=result.stderr.match(/WebSmoke\.java:\d+/)?.[0]??'WebSmoke.java'
    throw Error([mode,line,result.status??result.signal,...causes].join(' '))
  }
  return result.stdout
}
try {
  const links=new Map([...fixture('--browser').matchAll(/^browser-(\w+)=([\w-]{43})$/gm)].map(m=>[m[1],m[2]]))
  assert.equal(links.size,3)
  async function login(name,width=1360) {
    const context=await browser.newContext({ignoreHTTPSErrors:true,viewport:{width,height:850},colorScheme:'light'})
    await context.route('**/*',route=>new URL(route.request().url()).origin===origin?route.continue():route.abort())
    const page=await context.newPage()
    page.setDefaultTimeout(5500)
    page.on('pageerror',e=>errors.push(e.name))
    if (name==='EditorTwo') await page.clock.install()
    const code=links.get(name)
    links.delete(name)
    await page.goto(origin+'/#'+code).catch(()=>{throw Error('Private test navigation failed')})
    await page.getByRole('heading',{name:'Overview',exact:true}).waitFor()
    assert.equal(new URL(page.url()).hash.length,0)
    await page.locator('.stats strong').first().getByText('3',{exact:true}).waitFor()
    return page
  }
  const main=await login('EditorOne')
  const second=await login('EditorTwo',375)
  const viewer=await login('Viewer',360)
  const button=(page,name)=>page.getByRole('button',{name,exact:true})
  const open=(page,name)=>button(page,name).click()
  async function navigate(page,name) {
    const mobile=page.getByLabel('Section',{exact:true})
    if (await mobile.isVisible()) await mobile.selectOption({label:name})
    else await open(page,name)
  }
  async function capture(page,name) {
    if (process.env.RIVE_UI_IMAGES==='1') await page.screenshot({path:'.work/ui-check/'+name+'.png',fullPage:true})
  }
  await capture(main,'desktop')
  await capture(viewer,'mobile')
  for (const p of [main,second,viewer]) {
    await navigate(p,'Permission editor')
    await p.getByText(/^Revision /).waitFor()
  }
  await capture(second,'policy')
  assert.equal(await button(viewer,'Add to preview').count(),0)
  await viewer.getByText('Read-only access').waitFor()
  async function stage(p,node,action) {
    await p.getByLabel('Node',{exact:true}).fill(node)
    await p.getByRole('combobox',{name:'State'}).selectOption(action)
    await p.getByLabel('Duration',{exact:true}).fill('2h')
    await p.getByLabel('Context',{exact:true}).fill('world=spawn, server=local')
    await open(p,'Add to preview')
    await p.locator('.change').getByText(node,{exact:true}).waitFor()
  }
  await stage(main,'example.build','allow')
  await stage(second,'example.build','deny')
  await stage(main,'example.remove','deny')
  await open(main,'Remove example.remove from preview')
  assert.equal(await main.locator('.change').count(),1)
  main.once('dialog',dialog=>dialog.dismiss())
  await navigate(main,'Ranks')
  assert.ok(await main.locator('.preview').isVisible())
  await open(main,'Apply all changes')
  await main.getByText('Changes committed.').waitFor()
  await main.getByRole('cell',{name:'example.build'}).waitFor()
  await open(second,'Apply all changes')
  await second.getByRole('alert').filter({hasText:/conflicts/}).waitFor()
  assert.ok(await button(second,'Apply all changes').isDisabled())
  await open(second,'Review latest policy')
  await second.locator('.change').getByText(/Allow → Deny/).waitFor()
  await capture(second,'conflict')
  await open(second,'Apply all changes')
  await second.getByText('Changes committed.').waitFor()
  await second.getByRole('cell',{name:'Deny'}).waitFor()
  await stage(second,'example.timeout','allow')
  let prompts=0
  second.on('dialog',async dialog=>{prompts++;await dialog.dismiss()})
  await second.clock.fastForward(601000)
  await second.getByText(/Your session ended/).waitFor()
  assert.equal(prompts,0)
  assert.equal(await second.locator('.preview').count(),0)
  await navigate(viewer,'Audit log')
  await viewer.getByText('permission.panel',{exact:true}).first().waitFor()
  await open(viewer,'Dark mode')
  assert.ok(await button(viewer,'Light mode').isVisible())
  await capture(viewer,'audit')
  for (const width of [320,375,710,768,1024]) {
    await viewer.setViewportSize({width,height:760})
    assert.ok(await viewer.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'Document overflows at width '+width)
  }
  await stage(main,'example.revoked','allow')
  fixture('--revoke-browser')
  const rejected=main.waitForResponse(r=>r.url()===origin+'/api/policy' && r.request().method()==='POST')
  await open(main,'Apply all changes')
  assert.equal((await rejected).status(),401)
  await main.getByText(/Your session ended/).waitFor()
  assert.equal(await main.locator('main, .preview').count(),0)
  assert.equal(await main.getByText('example.revoked',{exact:true}).count(),0)
  await navigate(viewer,'Permission editor')
  await viewer.getByRole('cell',{name:'example.build'}).waitFor()
  assert.equal(await viewer.getByRole('cell',{name:'example.revoked'}).count(),0)
  await open(viewer,'Sign out')
  await viewer.getByText(/^Signed out\./).waitFor()
  assert.equal(await viewer.locator('main').count(),0)
  assert.deepEqual(errors,[])
  console.log('Panel sign-in, viewer restrictions, policy changes, conflict review, client expiry, live revocation, mobile layouts and sign out passed')
} finally {
  await browser.close()
}
