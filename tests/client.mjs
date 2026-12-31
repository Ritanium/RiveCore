// Minimal loopback-only Java 26.4.1 client for disposable offline Paper and Velocity fixtures.
import net from 'node:net'
import {menuCheck,menuWindow} from './menu-check.mjs'
import { randomBytes } from 'node:crypto'

function num(n) {
  const bytes = []
  while (n >= 128) { bytes.push((n & 127) | 128); n >>>= 7 }
  return Buffer.from([...bytes, n])
}
function string(s) { return Buffer.concat([num(Buffer.byteLength(s)), Buffer.from(s)]) }
function read(b) {
  let n = 0
  for (let i = 0; i < b.length && i < 5; i++) {
    n |= (b[i] & 127) << (7 * i)
    if (!(b[i] & 128)) return [n, i+1]
  }
  return [null, 0]
}

// Shared transport for scripted checks and the two-player decision fixture.
export function connect(name,{message=console.log,joined,closed,packet:observe}={}) {
  const proxy = process.env.RIVE_TEST_PROXY === '1'
  const port = proxy ? 25585 : 25584
  const socket = net.createConnection({port,host:'127.0.0.1',
    localAddress:process.env.RIVE_TEST_SECOND_SOURCE==='1'?'127.0.0.2':'127.0.0.1'})
  const send = (id,...parts) => {
    const buf = Buffer.concat([num(id), ...parts])
    socket.write(Buffer.concat([num(buf.length), buf]))
  }
  const menu=menuWindow(read,num,send)
  socket.on('connect', () => {
    send(0,num(779),string('localhost'),Buffer.from([port >> 8,port & 255,2]))
    send(0,string(name),randomBytes(16))
  })
  let stage = 'login', input = Buffer.alloc(0), started = false
  socket.on('data', chunk => {
    // A keepalive can arrive after the fixture has closed its write side.
    if (socket.writableEnded) return
    input = Buffer.concat([input,chunk])
    while (input.length) {
      const [len,offset] = read(input)
      if (len === null || input.length < offset+len) return
      const packet = input.subarray(offset,offset+len)
      input = input.subarray(offset+len)
      const [id,k] = read(packet)
      const body = packet.subarray(k)
      if (stage === 'login') {
        if (id === 0) throw Error(body.toString())
        if (id === 6) send(5)
        if (id === 2) { send(3); stage='config' }
      } else if (stage === 'config') {
        if (id === 2) throw Error(body.toString())
        if (id === 19 && process.env.RIVE_TEST_FACTOR) {
          // Protocol 779 custom click. Only use disposable credentials on the loopback fixture.
          const key = 'paper:dialog_click_callback'
          const callback = body.indexOf(Buffer.from(key))
          const marker = Buffer.from([11,0,2,105,100,0,0,0,4])
          // Compound keys may arrive in either order after proxy forwarding.
          const pos = body.indexOf(marker)
          const code = process.env.RIVE_TEST_FACTOR
          if (proxy && process.env.RIVE_TEST_NEXT_FACTOR) process.env.RIVE_TEST_FACTOR=process.env.RIVE_TEST_NEXT_FACTOR
          else delete process.env.RIVE_TEST_FACTOR
          delete process.env.RIVE_TEST_NEXT_FACTOR
          console.log('factor prompt')
          if (callback < 0 || pos < 0 || pos !== body.lastIndexOf(marker) || pos+marker.length+16>body.length || !/^(?:[0-9]{6}|[a-f0-9]{32})$/.test(code)) throw Error('Invalid test dialog')
          const payload = Buffer.concat([Buffer.from([10]),body.subarray(pos,pos+marker.length+16),
            Buffer.from([8,0,6]),Buffer.from('factor'),Buffer.from([0,code.length]),Buffer.from(code),Buffer.from([0])])
          send(8,string(key),num(payload.length),payload)
        }
        if (id === 15) send(7,num(0))
        if (id === 4) send(4,body)
        if (id === 3) { send(3); stage='play' }
      } else {
        observe?.(id,body)
        menu.receive(id,body)
        if (id === 33) console.log('disconnect',body.toString())
        if (id === 46) send(28,body)
        if (id === 70 && process.env.RIVE_TEST_RESPAWN === '1') send(12,num(0))
        if (id === 74) { const i=read(body)[1]; send(0,body.subarray(0,i+24),body.subarray(i+48,i+56)); send(44) }
        // A Velocity backend switch re-enters configuration on the same connection.
        if (id === 121 && proxy) { send(16); stage='config' }
        if (id === 125 || id === 34 || id === 67) message(body.toString('utf8').replace(/[^ -~]+/g,' '))
        if (id === 51) {
          console.log('joined', name)
          // Reconnecting on the death screen may not send another death packet.
          if (process.env.RIVE_TEST_RESPAWN === '1') setTimeout(() => send(12,num(0)),750)
          if (!started) {
            started=true
            setTimeout(()=>{if (!socket.destroyed) joined?.()},1500)
          }
        }
      }
    }
  })
  socket.on('close',()=>closed?.(stage==='play'))
  function command(cmd) {
    if (stage!=='play'||!socket.writable) throw Error('Client is not in play')
    if (cmd.startsWith('chat>')) {
      // Unsigned message and an empty acknowledgment window on disposable offline servers.
      const fields=Buffer.alloc(22)
      fields.writeBigInt64BE(BigInt(Date.now()),0)
      send(9,string(cmd.slice(5)),fields)
    } else send(7,string(cmd))
  }
  function suggest(id,command) {
    if (stage!=='play'||!socket.writable) throw Error('Client is not in play')
    send(15,num(id),string('/rivecore:'+command))
  }
  return {menu,command,suggest,playing:()=>stage==='play',close:()=>socket.end()}
}

if (import.meta.main) {
  const name=process.argv[2]||'RiveTest'
  const scenario=process.argv[3]
  const client=connect(name,{
    joined:next,
    closed:playing=>process.exit(playing && (!menus || menus.finished()) ? 0 : 1)
  })
  const menus=['--menus','--reviews'].includes(scenario)
    ?menuCheck(name,process.env.RIVE_TEST_PROXY==='1',client.menu,scenario):null
  const commands=menus?.steps??process.argv.slice(3)
  function next() {
    if (!commands.length) return
    if (!client.playing()) {setTimeout(next,100);return}
    const cmd=commands.shift()
    if (typeof cmd==='function') cmd()
    else client.command(cmd)
    setTimeout(next,1000)
  }
  setTimeout(client.close,menus?26000:22000)
}
