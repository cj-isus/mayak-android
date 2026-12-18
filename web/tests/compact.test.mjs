import test from 'node:test'
import assert from 'node:assert/strict'
import { bin,crc32 } from '../src/bytes.mjs'
import { compact,pairKeys,seal,open } from '../src/security.mjs'
import { single,ACK,hello } from '../src/framing.mjs'
import { profiles,compactMs } from '../src/profiles.mjs'
import { receiver,simulate,payload,same } from './channel.mjs'
import { me,pair } from './pair.mjs'

test('short AEAD retains the full 16-byte tag, canonical tail and authenticated length',async()=>{
  const {a,b}=await pair()
  const ab=await pairKeys(a.state.me,b.state.me),ba=await pairKeys(b.state.me,a.state.me)
  const plain=single(ACK,Uint8Array.of(0,0,0,1))
  const wire=await seal(ab.send,2,plain)
  assert.ok(compact(wire))
  assert.equal(wire.subarray(32).some(Boolean),false)
  const opened=await open(ba.receive,wire)
  assert.deepEqual(opened.slice(0,10),plain.slice(0,10))
  for(let i=0;i<384;i++) {
    const bad=wire.slice()
    bad[i>>3]^=1<<(i&7)
    await assert.rejects(open(ba.receive,bad))
  }
  const long=await seal(ab.send,3,single(0,new Uint8Array(9)))
  assert.equal(compact(long),false)
  long.fill(0,32)
  await assert.rejects(open(ba.receive,long))
})
test('actual text length controls duration without truncating Cyrillic, emoji or signatures',async()=>{
  const {a,b}=await pair()
  for (const [text,small] of [['На связи',true],['Встречаемся',false],['👋👋',true],['👋👋!',false],['ёЁ',true],['а'.repeat(25),false]]) {
    await a.compose(me(b),{text})
    const m=a.state.messages.at(-1)
    for(const encoded of m.routes[0].wires) {
      const wire=bin(encoded)
      assert.equal(compact(wire),small)
      await b.receive(wire,{mode:0})
    }
    assert.equal(b.state.messages.at(-1).text,text)
  }
  for(const raw of hello(a.state.me)) assert.equal(compact(raw),false)
})

for (const [mode,profile] of profiles.entries()) {
  test(profile.title+': compact waveform length, cross-platform fingerprint and dynamic profile detection',async()=>{
    const rx=await receiver(31)
    const wire=Uint8Array.from({length:48},(_,i)=>i).fill(0,32)
    const tiny=rx.encode(wire,mode)
    assert.equal(tiny.length,compactMs[mode]*48)
    const expected=[137849334,1273017990,1899991436,4135286324,3419808338]
    assert.equal(crc32(new Uint8Array(tiny.buffer)),expected[mode])
    for(const short of [true,false,true,false]) {
      const frame=payload(mode*8+Number(short))
      if(short) {frame[0]&=127;frame.fill(0,32)}
      const pcm=rx.encode(frame,mode)
      const wave=Int16Array.from(pcm,x=>Math.round(x/18))
      assert.equal(pcm.length,(short?compactMs[mode]:profile.ms)*48)
      const results=rx.feed(wave).concat(rx.feed(new Int16Array(1909)))
      assert.equal(results.filter(f=>same(f.wire,frame) && f.mode===mode).length,1)
    }
  })
}
for (const mode of [0,1,2,3]) {
  for(const scenario of ['near','desk','movement']) test('short packet '+mode+' '+scenario,async()=>{
    const rx=await receiver()
    const frame=payload(123)
    frame[0]&=127;frame.fill(0,32)
    const results=rx.feed(simulate(rx.encode(frame,mode),51122,scenario==='movement'?'motion':scenario))
    assert.ok(results.some(f=>same(f.wire,frame)))
  })
}
