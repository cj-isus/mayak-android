import assert from 'node:assert/strict'
import test from 'node:test'
import { bin,b64,concat,crc32,packText,unpackText,utf,random } from '../src/bytes.mjs'
import { invitation,pairKeys,open,seal,parseCard,readCode,card,identity,qrData } from '../src/security.mjs'
import { frameList,prepare,unpack,describe,single,Envelopes,hello,relayPair } from '../src/framing.mjs'
import { pair,user,me,clock,route } from './pair.mjs'

test('lossless Russian packing, mixed text, byte boundaries, whitespace and emoji',async () => {
  assert.equal(packText('Встречаемся в 19:30').data.length,19)
  assert.equal(packText('Ёж, съешь ещё…').cp,true)
  assert.equal(packText('Привет 👋').cp,false)
  for(const s of ['𐌀','ß','к','Ёж','\uFEFFслово','0','  №1 🎸\n\n','𝄞','⏳','汉语','é','🧑🏽‍🚀','Всё на связи!',...Array.from({length:220},(_,i)=>'ы'.repeat(i+1))]) {
    const {cp,data}=packText(s)
    assert.equal(unpackText(data,cp),s)
    const p=prepare({text:s})
    const parts=frameList(p).map((f,i)=>unpack(f,i+1))
    assert.ok(parts.every(t=>t.first===1))
    assert.equal((await describe(p.type,concat(...parts.map(x=>x.data)))).text,s)
  }
  assert.throws(()=>packText('\uD800'))
  assert.throws(()=>prepare({text:''}))
  assert.throws(()=>prepare({text:'Я'.repeat(6118)}))
  assert.equal(prepare({text:'Я'.repeat(6117)}).count,255)
  assert.equal(prepare({text:'Я'.repeat(24)}).count,1)
  assert.equal(prepare({text:'Я'.repeat(25)}).count,2)
})
test('framing rejects invalid segment metadata and overlong plaintext',async () => {
  for(const [a,b] of [[0,0],[0,1],[1,1],[2,2],[255,31],[254,254]]) {
    const frame=new Uint8Array(26);frame[0]=a;frame[1]=b
    assert.throws(()=>unpack(frame,1))
  }
  assert.throws(()=>single(1,new Uint8Array(25)))
  assert.throws(()=>single(8,new Uint8Array(1)))
  for(const data of [[255,0,1],[4,0,1],[1,1,1],[0,0,0],[3,0,2]]) {
    await assert.rejects(describe(7,Uint8Array.from(data)))
  }
})
test('identity cards carry only public data, reject self and wrong code',async () => {
  const time=clock()
  const a=await user(time,'Иван')
  const b=await user(time,'Слава')
  const data=invitation(a.state.me)
  assert.ok(!data.includes(a.state.me.secret))
  const {peer}=await readCode(data)
  assert.deepEqual(Object.keys(peer).sort(),['id','label','pub'])
  await assert.rejects(a.inspect(peer))
  await assert.rejects(b.verify(peer,'неверно'))
  await assert.rejects(b.verify({...peer,id:'__proto__'},await b.inspect(peer)))
  assert.equal(Object.keys(b.state.peers).length,0)
  const bad=card(peer)
  bad[0]=2
  await assert.rejects(parseCard(bad))
  for(const code of [data+'!', 'http://example.test/', 'M2.D.AA', 'M2.K.','M2.D.'+'A'.repeat(3001)])
    await assert.rejects(readCode(code))
})
test('ECDH directions differ, sequence, routing hint and every ciphertext byte are authenticated',async () => {
  const [a,b,c]=await Promise.all(['A','B','C'].map(identity))
  const [ab,ba,ca]=await Promise.all([pairKeys(a,b),pairKeys(b,a),pairKeys(c,a)])
  assert.equal(ab.code,ba.code)
  assert.notEqual(ab.code,ca.code)
  assert.notDeepEqual(ab.send.prefix,ab.receive.prefix)
  const plain=random(26)
  plain[0]=0
  const wire=await seal(ab.send,16777217,plain)
  assert.equal(wire.length,48)
  assert.deepEqual(await open(ba.receive,wire),plain)
  for(let i=0;i<wire.length*8;i++) {
    const x=wire.slice(); x[i>>3]^=1<<(i&7)
    await assert.rejects(open(ba.receive,x))
  }
  await assert.rejects(open(ca.receive,wire))
  await assert.rejects(open(ab.receive,wire))
  for(const seq of [0,-1,1.5,2**32,NaN]) await assert.rejects(seal(ab.send,seq,plain))
  assert.notDeepEqual(await seal(ab.send,2,plain),await seal(ab.send,3,plain))
})
test('QR wire format is canonical and independent of acoustic profile',async () => {
  const packets=Array.from({length:32},()=>random(48))
  assert.deepEqual((await readCode(qrData(packets.map(b64)))).wires,packets)
  for(const bad of ['!','=','AA/','AB','0','会','AAA+']) assert.throws(()=>bin(bad))
  assert.equal(crc32(utf('123456789')),0xcbf43926)
})
test('two-part acoustic pairing works out of order, with short Unicode alias, and rejects noise',async () => {
  const obj=await identity('Иван 👋 Родыгин')
  const fragments=hello(obj), incoming=new Envelopes()
  assert.equal(await incoming.accept(fragments[1],0),null)
  const {peer}=await incoming.accept(fragments[0],1)
  assert.equal(peer.id,obj.id)
  assert.ok(obj.label.startsWith(peer.label))
  await incoming.accept(fragments[0],2000)
  fragments[1][11]^=1
  await assert.rejects(incoming.accept(fragments[1],2100))
  await incoming.accept(fragments[0],50000)
  assert.equal(await incoming.accept(fragments[1],96000),null)
  const sealed=random(48); sealed[0]=0
  const pair=relayPair(sealed,120000)
  await incoming.accept(pair[0],110000)
  await assert.rejects(incoming.accept(pair[1],120000))
})
test('tampering, unknown keys and replay fail before adding history or ACK',async () => {
  const {a,b,time}=await pair()
  const c=await user(time,'В стороне')
  await a.compose(me(b),{text:'Только адресату'})
  const [wire]=route(a).wires.map(x=>bin(x))
  assert.equal((await c.receive(wire)).status,'unverified')
  for(let i=0;i<48;i++) {
    const forged=wire.slice(); forged[i]^=1
    assert.equal((await b.receive(forged)).status,'unverified')
  }
  assert.equal(b.state.messages.length,0)
  assert.equal(b.state.controls.length,0)
  assert.equal((await b.receive(wire)).status,'message')
  assert.equal((await b.receive(wire)).status,'duplicate')
  assert.equal(b.state.messages.length,1)
  await b.clearHistory(me(a))
  assert.equal((await b.receive(wire)).status,'duplicate')
  assert.equal(b.state.messages.length,0)
})
