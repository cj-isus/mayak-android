import test from 'node:test'
import assert from 'node:assert/strict'
import { pair,pass,route,me } from './pair.mjs'
import { bin,random } from '../src/bytes.mjs'
import { guestAddress,invitation,readCode } from '../src/security.mjs'
import { hello,READ,ACK } from '../src/framing.mjs'
import { selectMode } from '../src/profiles.mjs'
import { Chat } from '../src/chat.mjs'

test('corrupt discovery, untrusted metadata and corrupt GCM cannot block a pending send',async()=>{
  const {a,b,time}=await pair()
  await a.configure({discoverUntil:time.now()+30000})
  const frames=hello(b.state.me)
  frames[0][31]^=4
  await a.receive(frames[0])
  assert.equal((await a.receive(frames[1])).status,'unverified')
  for(let n=0;n<16;n++) {
    const bad=random(48)
    bad[0]=255;bad[1]=240+n;bad[2]=52
    assert.equal((await a.receive(bad)).status,'unverified')
  }
  assert.equal(Object.keys(a.state.nearby).length,0)
  await a.compose(me(b),{text:'Жду'})
  assert.equal((await a.next()).kind,'data')
})
test('silent waiting period on the last attempt remains available to a late acknowledgement',async()=>{
  const {a,b,time}=await pair()
  await a.configure({retry:false})
  await a.compose(me(b),{text:'Да'})
  await pass(a,b,time)
  assert.equal(route(a).stage,'waiting')
  time.step(200)
  await a.tick()
  assert.equal(route(a).stage,'waiting')
  time.step(3300)
  await a.tick()
  assert.equal(route(a).stage,'paused')
  assert.equal(await a.next(),null)
  await pass(b,a,time)
  assert.equal(route(a).stage,'delivered')
})
test('range retries are finite, always ultrasonic and can be manually restarted',async()=>{
  const {a,b,time}=await pair()
  await a.configure({profile:'range'})
  const id=await a.compose(me(b),{text:'Ок'})
  for(const mode of [1,2,2,3]) {
    const {job}=await pass(a,b,time,{lost:true})
    assert.equal(job.mode,mode)
    time.step(17000)
    await a.tick()
  }
  assert.equal(route(a).stage,'paused')
  assert.equal(await a.next(),null)
  await a.retry(id)
  const job=await a.next()
  assert.equal(job.attempt,1)
  assert.equal(job.mode,1)
})
test('interrupted control is reserved once, preempted by a new message and resumed unchanged',async()=>{
  const {a,b,time}=await pair()
  await b.compose(me(a),{text:'Передача'})
  await pass(b,a,time)
  time.step(300)
  const reserved=await a.next()
  assert.equal(reserved.type,ACK)
  const urgent=await a.compose(me(b),{text:'Важно'})
  assert.equal((await a.next()).id,urgent)
  await pass(a,b,time)
  const after=await a.next()
  assert.deepEqual(after.wires,reserved.wires)
  await pass(a,b,time)
  assert.equal(route(b).stage,'delivered')
})
test('simultaneous probes do not mark another contact as delivered',async()=>{
  const {a,b,time}=await pair()
  await a.startProbe(me(b),'30 см',3)
  const modes=[]
  for(let i=0;i<12;i++){
    const {job}=await pass(a,b,time)
    modes.push(job.mode)
    time.step(250)
    await pass(b,a,time)
  }
  assert.equal(a.state.tests[0].winner,0)
  assert.equal(a.state.tests[0].rows.length,12)
  assert.equal(a.state.messages.length,0)
  assert.equal(b.state.messages.length,0)
  assert.deepEqual(modes,[0,1,2,3,0,1,2,3,0,1,2,3])
})
test('retries learn independently and QR confirmation cannot train an acoustic route',async()=>{
  const {a,b,time}=await pair()
  await a.compose(me(b),{text:'Код'},'qr')
  await b.receive(bin(route(a).wires[0]),{source:'qr'})
  const ack=await b.answerCode(b.state.messages[0].id)
  await a.receive(bin(ack),{source:'qr'})
  assert.equal(a.state.peers[me(b)].radio.reduce((n,r)=>n+r.ok,0),0)
  await a.compose(me(b),{text:'Ок'})
  await pass(a,b,time,{lost:true})
  time.step(3000)
  await pass(a,b,time)
  time.step(300)
  // The pending QR response can be sent again, followed by the new receipt.
  for(let i=0;i<2 && b.state.controls.length;i++) await pass(b,a,time)
  assert.equal(selectMode(a.state.peers[me(b)],'auto',0,time.now()),1)
  assert.equal(selectMode(b.state.peers[me(a)],'auto',0,time.now()),0)
})
test('guest address is HTTPS with a public card in a fragment, never a secret or query',async()=>{
  const {a}=await pair()
  const url=guestAddress('https://example.test/guest/',a.state.me)
  assert.equal(new URL(url).hash,'#'+invitation(a.state.me))
  assert.equal(new URL(url).search,'')
  assert.ok(!url.includes(a.state.me.secret))
  assert.equal((await readCode(new URL(url).hash.slice(1))).peer.id,me(a))
  for(const addr of ['data:text/html,test','http://example.test','https://user@a.test',
    'https://a.test?q=2','https://a.test#key','file:///tmp/guest.html','https://appassets.androidplatform.net/'])
    assert.throws(()=>guestAddress(addr,a.state.me))
})
test('read receipts stop immediately after revocation, with a different reserved nonce',async()=>{
  const {a,b,time}=await pair()
  await b.configure({read:true})
  await a.compose(me(b),{text:'Просмотр'})
  await pass(a,b,time)
  await b.markRead(me(a),[b.state.messages[0].id])
  time.step(500)
  const pending=await b.next()
  assert.equal(pending.type,READ)
  await b.configure({read:false})
  const delivery=await b.next()
  assert.equal(delivery.type,ACK)
  assert.notEqual(pending.wires[0].slice(0,8),delivery.wires[0].slice(0,8))
  await pass(b,a,time)
  assert.equal(route(a).stage,'delivered')
})
test('grouped ACKs carry at most six positions and suppress endless echoes',async()=>{
  const {a,b,time}=await pair()
  for(let i=0;i<15;i++) {
    await a.compose(me(b),{text:'Тест '+i})
    await pass(a,b,time)
  }
  assert.deepEqual(b.state.controls.map(c=>c.ids.length),[6,6,3])
  time.step(250)
  for(let i=0;i<3;i++) await pass(b,a,time)
  assert.ok(a.state.messages.every(m=>m.routes[0].stage==='delivered'))
  assert.equal(await a.next(),null)
  assert.equal(await b.next(),null)
})
test('a late replay beyond the sequence window is rejected, including after process death',async()=>{
  const {a,b,time}=await pair()
  await a.compose(me(b),{text:'Прежнее'})
  const first=(await pass(a,b,time)).job
  await a.change(s=>{s.peers[me(b)].tx+=4500})
  await a.compose(me(b),{text:'Новое'})
  await pass(a,b,time)
  const restored=await Chat.create(b.vault,time)
  assert.equal((await restored.receive(bin(first.wires[0]),{mode:0})).status,'stale')
  assert.equal(restored.state.messages.length,2)
})
test('sequence exhaustion fails before any packet escapes',async()=>{
  const {a,b}=await pair()
  await a.change(s=>{s.peers[me(b)].tx=0xffffffff})
  await assert.rejects(a.compose(me(b),{text:'Лимит'}),/счётчик/)
  assert.equal(await a.next(),null)
  assert.equal(a.state.peers[me(b)].tx,0xffffffff)
})
