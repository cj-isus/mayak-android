import assert from 'node:assert/strict'
import { Chat } from '../src/chat.mjs'
import { readCode,invitation } from '../src/security.mjs'
import { bin } from '../src/bytes.mjs'
import { profiles,playTime } from '../src/profiles.mjs'
export function vault() {
  return {value:null,async save(next) {
    if (this.fail) throw new Error('test: disk full')
    assert.equal(next.rev,(this.value?.rev || 0)+1)
    this.value=JSON.parse(JSON.stringify(next))
  }}
}
export function clock() {
  let ms=1797589900000
  return {now:()=>ms,step:n=>{ms+=n}}
}
export const user=async (time,name) => {
  const x = await Chat.create(vault(),time)
  await x.configure({name})
  return x
}
export const me=x=>x.state.me.id
export async function connect(a,b) {
  const cardA=(await readCode(invitation(a.state.me))).peer
  const cardB=(await readCode(invitation(b.state.me))).peer
  const [code1,code2]=await Promise.all([a.inspect(cardB),b.inspect(cardA)])
  assert.equal(code1,code2)
  await Promise.all([a.verify(cardB,code1),b.verify(cardA,code2)])
}
export async function pair() {
  const time=clock()
  const [a,b]=await Promise.all([user(time,'Иван'),user(time,'Вячеслав')])
  await connect(a,b)
  return {a,b,time}
}
export const route=(x,index=0,peer=0)=>x.state.messages[index].routes[peer]
export async function pass(a,b,time,{lost=false,decide,quality=97,offset=1.2}={}) {
  await a.tick()
  const job=await a.next()
  assert.ok(job,'no packet to send')
  decide?.(job)
  time.step(playTime(job.wires.length,job.mode))
  await a.sent(job)
  const events=[]
  if (!lost) for (const raw of job.wires) {
    events.push(await b.receive(bin(raw),{source:'sound',mode:job.mode,quality,offset}))
  }
  return {job,events}
}
export async function exchange(a,b,time,limit=80) {
  for(let i=0;i<limit;i++) {
    await Promise.all([a.tick(),b.tick()])
    if (await a.next()) await pass(a,b,time)
    else if (await b.next()) await pass(b,a,time)
    else if(!a.state.controls.length && !b.state.controls.length &&
        ![a,b].some(x=>x.state.messages.some(m=>m.routes?.some(r=>['queued','waiting'].includes(r.stage))))) return
    time.step(390)
  }
  assert.fail('control loop did not finish in '+limit+' steps')
}
