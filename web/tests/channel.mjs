import model from '../vendor/undertone/channel.cjs'
import { readFileSync } from 'node:fs'
import { makeModem } from '../src/dsp.mjs'
import { createHash } from 'node:crypto'

export const wasm = () => readFileSync(new URL('../dist/air.wasm', import.meta.url))
export const receiver = (mask = 15) => makeModem(wasm(), mask)
export const payload = i => new Uint8Array(createHash('sha512').update('Mayak v2/' + i).digest().subarray(0, 48))
export const same = (a,b) => a.length === b.length && a.every((v,i) => v === b[i])
export const names = ['fast', 'balanced', 'steady', 'upper', 'audible']
export const scenes = {
  near: ['near', { noise: .2 }],
  desk: ['desk', { noise: .33 }],
  room: ['room', {}],
  weak: ['weak', {}],
  roomNoise: ['room', { refRms: .004 }],
  weakNoise: ['weak', { refRms: .004 }],
  clock: ['desk', { noise: .33, ppm: 120 }],
  motion: ['desk', { noise: .33, ppm: -500 }],
  dropout: ['desk', { noise: .33, drops: 1, dropFill: true, dropLen: 864 }],
  clicks: ['desk', { noise: .33, clicks: 2 }],
  cutoff22: ['desk', { noise: .33, cutoff: 22050 }],
  cutoff21: ['desk', { noise: .33, cutoff: 21000 }],
  cutoff20: ['desk', { noise: .33, cutoff: 20000, refRms: .004 }],
  away: ['away', {}],
  hard: ['hard', {}]
}
export function simulate(pcm, seed, scenario) {
  const [name, params] = scenes[scenario]
  const opts = model.scene(name, seed, { ...params, lead: .15 + (seed*.61803398875%1)*.1, tail: .25 })
  const rendered = model.channel(Float32Array.from(pcm, x => x/32768), 48000, opts)
  return Int16Array.from(rendered, x => Math.max(-32768, Math.min(32767, Math.round(x*32768))))
}
export function trial(rx, mode, scenario, seed, tiny=false) {
  rx.reset(15)
  const frame = payload(seed)
  if(tiny) {frame[0]&=127;frame.fill(0,32)}
  const tx = rx.encode(frame, mode)
  const input = simulate(tx, seed, scenario)
  const start = performance.now()
  const candidates = rx.feed(input)
  const ms = performance.now()-start
  const hits = candidates.filter(f => same(f.wire, frame))
  return { mode: names[mode], scenario, seed,tiny, ok: hits.length > 0, candidates: candidates.length,
    quality: candidates.find(f => f.mode === mode)?.quality ?? 0,
    offset: hits[0]?.offset, duration: tx.length/48, decoding: Math.round(ms*10)/10 }
}
