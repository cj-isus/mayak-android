import test from 'node:test'
import assert from 'node:assert/strict'
import { receiver, names, payload, same, trial, simulate } from './channel.mjs'
import model from '../vendor/undertone/channel.cjs'
import { crc32 } from '../src/bytes.mjs'

test('Android JNI and WASM golden wire', async()=>{
  const rx=await receiver()
  const wire=Uint8Array.from({ length:48 },(_,i)=>i)
  const digest=[0,1,2,3,4].map(mode=>crc32(new Uint8Array(rx.encode(wire,mode).buffer)))
  assert.deepEqual(digest,[1568799199,3246525745,2944768358,2259479274,2419887225])
})

const length = [36096,72192,266688,266688,18048]
const silence = n => new Int16Array(n)
const join = (...parts) => {
  const pcm = silence(parts.reduce((n, a) => n + a.length,0))
  let p = 0
  for (const a of parts) { pcm.set(a,p); p+=a.length }
  return pcm
}

// Integrate Hann-windowed spectral energy, not the height of one FFT bin.
// Ratios are digital dBc. These are not SPL or a human audibility test.
export function spectrum(samples) {
  const n=4096, re = new Float64Array(n), im = new Float64Array(n)
  let total=0, below18=0, below20=0
  for (let p=0; p+n<=samples.length; p+=n/2) {
    for (let k=0;k<n;k++) re[k]=samples[p+k]*(.5-.5*Math.cos(2*Math.PI*k/n))
    im.fill(0)
    model.fft(re, im, false)
    for (let i=0; i<n/2; i++) {
      const power = re[i]**2 + im[i]**2
      const hz = i*48000/n
      total += power
      if (hz >= 100 && hz < 18000) below18 += power
      if (hz >= 100 && hz < 20000) below20 += power
    }
  }
  return { low: 10*Math.log10(below18/total), audible: 10*Math.log10(below20/total) }
}

for (const [mode, name] of names.entries()) {
  test(name + ': unknown start, odd chunk boundaries and bounded envelope', async () => {
    const rx = await receiver(31)
    for (const n of [1,37,245,573]) {
      const frame = payload(n)
      const pcm = rx.encode(frame,mode)
      assert.equal(pcm.length,length[mode])
      assert.ok(pcm.every(x => Math.abs(x) <= 5899))
      assert.equal(pcm[0],0)
      assert.equal(pcm.at(-1),0)
      const samples=join(silence(n), pcm, silence(819))
      const results=[]
      let progress=false
      for (let k=0; k<samples.length; k+=623) {
        results.push(...rx.feed(samples.subarray(k,k+623)))
        progress ||= Math.floor(rx.activity()/1000)===mode+1
      }
      assert.ok(progress)
      assert.equal(results.filter(f => same(f.wire,frame) && f.mode===mode && f.quality>=98).length,1)
    }
  })
  test(name + ': signal band and smooth transitions', async t => {
    const rx = await receiver()
    const pcm = rx.encode(payload(517),mode)
    const power = spectrum(pcm)
    t.diagnostic(JSON.stringify(power))
    if (mode===4) {
      assert.ok(power.audible > -1)
      assert.equal(rx.feed(join(pcm,silence(2048))).some(x=>x.mode===4),false)
    } else {
      assert.ok(power.low < -73)
      assert.ok(power.audible < -55)
    }
  })
}

test('bad packet sizes and modes are rejected', async () => {
  const rx = await receiver()
  for (const n of [0,47,49,65536]) assert.throws(()=>rx.encode(new Uint8Array(n),0))
  for (const m of [-1,5,NaN,null,1.3,1e99]) assert.throws(()=>rx.encode(payload(2),m))
})
test('stream can start with partial frames and switch profiles',async () => {
  const rx = await receiver()
  const signals = [0,1,2,3,1,0].map((mode,i)=>rx.encode(payload(i),mode))
  rx.feed(signals[0].subarray(14000))
  const all=rx.feed(join(...signals.flatMap(pcm=>[silence(1987),pcm]),silence(4000)))
  for (const i of signals.keys()) assert.ok(all.some(f => same(f.wire,payload(i))), 'missing ' + i)
})
test('repeated silence, tonal interferers and independent noise do not pass as data',async () => {
  const rx = await receiver()
  const rand = model.rng(7341)
  for(const f of [0,1200,20625,21750,22340,23333]) {
    const noise = Int16Array.from({ length: 48000*7 }, (_,i) =>
      f===0 ? 0 : 2100*rand.gauss() + 12000*Math.sin(i*2*Math.PI*f/48000))
    const events=rx.feed(noise)
    assert.equal(events.filter(x=>x.quality>90).length,0)
    assert.equal(rx.activity(),0)
  }
})
test('interruption clears the old decoder and an intact retry can finish',async () => {
  const rx = await receiver()
  const tx = rx.encode(payload(12),0)
  rx.feed(tx.subarray(0,20000))
  assert.ok(rx.activity())
  rx.reset(15)
  assert.equal(rx.activity(),0)
  const result=rx.feed(join(tx.subarray(20000),tx,silence(2048)))
  assert.equal(result.filter(f=>same(f.wire,payload(12))).length,1)
})
for (const [scenario, modes] of Object.entries({
  near:[0,1,2,3], desk:[0,1,2,3], clock:[0,1], motion:[0,1], dropout:[0,1], weakNoise:[1,2], cutoff21:[1]
})) for (const mode of modes) {
  test(names[mode]+': '+scenario+' with unknown gain, delay and room response',async () => {
    const rx = await receiver()
    for (let i=0;i<3;i++) assert.ok(trial(rx,mode,scenario,24501+i).ok,'seed '+(24501+i))
  })
}
test('two complementary losses fail separately and combine to one exact wire',async()=>{
  const rx=await receiver()
  const frame=payload(30099)
  const pcm=rx.encode(frame,0)
  const trials=[]
  for(const start of [.22,.60]) {
    const w=pcm.slice()
    w.fill(0,Math.floor(w.length*start),Math.floor(w.length*(start+.34)))
    trials.push(rx.feed(join(w,silence(8700))))
  }
  assert.ok(trials.every(list=>list.some(f=>!f.combined && !same(f.wire,frame))))
  assert.equal(trials.flat().filter(f=>!f.combined && same(f.wire,frame)).length,0)
  assert.ok(trials[1].some(f=>f.combined && same(f.wire,frame)))
})
test('ultrasound-blocking capture path fails closed',async () => {
  const rx=await receiver()
  const frame=payload(517)
  for(let mode=0;mode<4;mode++) {
    assert.ok(!rx.feed(simulate(rx.encode(frame,mode),517,'cutoff20')).some(x=>same(x.wire,frame)))
  }
})
