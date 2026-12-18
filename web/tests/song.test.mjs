import test from 'node:test'
import assert from 'node:assert/strict'
import { composeSong,musicSeconds,readSong,wavMono,reader } from '../src/song.mjs'
import { b64,bin } from '../src/bytes.mjs'
import { pair,me,route } from './pair.mjs'
import { payload } from './channel.mjs'
import { recording } from './song-fixture.mjs'

test('WAV export is verified after quantization, stereo intact and the real contact decrypts',async()=>{
  const {a,b}=await pair()
  const msg='Музыка внутри'
  await a.compose(me(b),{text:msg},'music')
  const wires=route(a).wires
  const channels=recording(19,2)
  const {bytes,info}=composeSong(channels,wires)
  assert.ok(info.copies>=2)
  assert.equal(bytes.length,44+48000*19*2*2)
  const decoded=readSong([wavMono(bytes)])
  assert.deepEqual(decoded,wires)
  assert.equal((await b.receive(bin(decoded[0]),{source:'music'})).status,'message')
  assert.equal(b.state.messages[0].text,msg)
  assert.equal((await b.receive(bin(decoded[0]),{source:'music'})).status,'duplicate')
})
test('streamed music messages can have multiple packets, timing offset and arbitrary input blocks',()=>{
  const wires=[payload(823),payload(824)].map(b64)
  const {bytes}=composeSong(recording(32,1),wires)
  const push=reader()
  push(new Float32Array(3755))
  const mono=wavMono(bytes)
  let decoded
  for(let i=0;i<mono.length && !decoded;i+=1327) decoded=push(mono.subarray(i,i+1327))
  assert.deepEqual(decoded,wires)
})
test('a silent, too short or unmarked file is never reported as a verified musical message',()=>{
  const wires=[b64(payload(925))]
  assert.equal(readSong(recording(10,1)),null)
  assert.throws(()=>composeSong([new Float32Array(48000*10)],wires),/WAV/)
  assert.throws(()=>composeSong([new Float32Array(48000)],wires),/запись/)
  assert.throws(()=>musicSeconds(23))
})
