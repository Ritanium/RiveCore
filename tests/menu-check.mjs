// Protocol 779, disposable direct Paper fixture only. See docs/Menus.md for the required data.
import assert from 'node:assert/strict'

export function menuWindow(read,num,send) {
  let screen,opened=0
  function receive(id,body) {
    if (id===61) {
      const [window,length]=read(body)
      opened++
      screen={window,state:null,title:body.subarray(length),items:Buffer.alloc(0)}
    } else if (screen && (id===18 || id===19 || id===21)) {
      const [window,length]=read(body)
      if (window!==screen.window) return
      if (id===18) {screen=undefined;return}
      const [state,size]=read(body.subarray(length))
      screen.state=state
      if (id===19) screen.items=body.subarray(length+size)
    }
  }
  function expect(title,include=[],exclude=[]) {
    assert.ok(screen?.title.includes(title),'Expected open menu '+title)
    assert.ok(screen.state!==null && screen.items.length>0,'Expected menu contents')
    for (const value of include) assert.ok(screen.items.includes(value),'Missing menu item '+value)
    for (const value of exclude) assert.ok(!screen.items.includes(value),'Unexpected menu item '+value)
  }
  function click(slot,mode=0,button=0) {
    assert.ok(screen?.window>0 && screen.state!==null)
    // Pickup, quick move or hotbar swap. The fixture never predicts any item transfer.
    send(18,num(screen.window),num(screen.state),Buffer.from([0,slot,button]),num(mode),num(0),Buffer.from([0]))
  }
  function dismiss() {
    assert.ok(screen?.window>0)
    send(19,num(screen.window))
    screen=undefined
  }
  function closed() {assert.ok(!screen,'Expected closed menu')}
  function matches(title,include=[]) {
    return screen?.title.includes(title) && screen.state!==null && include.every(value=>screen.items.includes(value))
  }
  return {receive,expect,click,dismiss,closed,matches,isClosed:()=>!screen,openCount:()=>opened}
}

export function menuCheck(name,proxy,{expect,click,closed},scenario) {
  assert.ok(!proxy && name==='RiveTest','Use only the direct RiveTest fixture')
  let complete=false
  function first() {expect('Homes',['home00','home44','Next','Search'],['home45','Previous'])}
  function second() {expect('Homes',['home45','home46','Previous'],['home00','Next'])}
  const steps=scenario==='--reviews'?[
    'rivecore:punishments SecondTest',
    ()=>{expect('History',['review fixture']);click(0)},
    ()=>{expect('Punishment details',['Evidence']);click(0)},
    ()=>{expect('Evidence',['Add evidence']);click(49)},
    closed,'rivecore:reports',
    ()=>{expect('Reports',['help fixture']);click(0)},
    ()=>{expect('Ticket details',['Ticket details','Claim ticket']);click(49)},
    closed,'rivecore:reports closed',
    closed,'rivecore:punishmentinfo 00000000-0000-0000-0000-000000000000',
    ()=>{closed();complete=true;console.log('Moderation and report checks passed')}
  ]:[
    'rivecore:homes',
    ()=>{first();click(0,1)},
    ()=>{first();click(0,0,1)},
    ()=>{first();click(0,2,0)},
    ()=>{first();click(81,1)},
    ()=>{first();click(53);click(53)},
    ()=>{second();click(47)},
    closed,'chat>HOME46',
    ()=>{expect('Homes',['home46','Back to all'],['home45','home00']);click(51)},
    ()=>{second();click(45)},
    ()=>{first();click(47)},
    'chat>no_such_home',
    ()=>{expect('Homes',['No entries to display','Back to all'],['home00']);click(49)},
    closed,'rivecore:warps',
    ()=>{expect('Warps',['No entries to display']);click(49)},
    closed,'rivecore:kits',
    ()=>{expect('Kits',['No entries to display']);click(49)},
    ()=>{closed();complete=true;console.log('Menu interaction checks passed')}
  ]
  return {steps,finished:()=>complete}
}
