import { receiver, trial, scenes, names } from './channel.mjs'
import { writeFileSync } from 'node:fs'
const n = Number(process.argv[2] || 12)
const seed = Number(process.env.MAYAK_SEED || 24501)
const results = []
const rx = await receiver()
const modes = process.env.MAYAK_MODES?.split(',').map(Number) ?? [0,1,2,3]
for (const scenario of process.env.MAYAK_CASES?.split(',') ?? Object.keys(scenes)) {
  const row = [scenario.padEnd(13)]
  for (const mode of modes) {
    const group = []
    for (let i=0; i<n; i++) group.push(trial(rx,mode,scenario,seed+i,process.env.MAYAK_SHORT==='1'))
    results.push(...group)
    const good = group.filter(r => r.ok).length
    const synced = group.filter(r => r.quality).length
    row.push(names[mode] + ' ' + good + '/' + synced + '/' + n)
  }
  console.log(...row)
}
const timing = results.map(r => r.decoding/r.duration*100).sort((a,b) => a-b)
console.log('Digital model only. OK / synchronized / total. Decoder median and p95 CPU time per second of audio (% real time):',
  timing[Math.floor(timing.length/2)].toFixed(2), timing[Math.floor(timing.length*.95)].toFixed(2))
if (process.argv[3]) writeFileSync(process.argv[3], JSON.stringify(results,null,2))
