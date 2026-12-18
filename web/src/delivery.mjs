import { b64, bin, check, concat, number, random, u32 } from './bytes.mjs'
import { ACK, READ, PART, PING, PONG, isExpired, single } from './framing.mjs'
import { bestMode, initialStats, profiles, quietOnly, remember, selectMode, timeout } from './profiles.mjs'
import { seal } from './security.mjs'

export const delivered = r => r.stage==='delivered'||r.stage==='read'
export const cancelled = r => delivered(r) || r.stage==='stopped'
export const jobId = () => b64(random(9))
export const known = (state,id) => {
  const peer=state.peers[id]
  check(peer?.verified,'Проверьте код контакта на обоих устройствах')
  return peer
}
export function newPeer(card,saved) {
  return { id:card.id, pub:card.pub,label:card.label,verified:true,tx:saved?.tx||0,top:saved?.top||0,
    seen:saved?.seen||{},radio:saved?.radio||initialStats(),calibrated:saved?.calibrated }
}

export function prune(s, now) {
  s.messages=s.messages.filter(m=>!isExpired(m,now))
  s.controls=s.controls.filter(c=>!isExpired(c,now))
  s.carry=s.carry.filter(c=>!isExpired(c,now))
  s.partials=s.partials.filter(p=>now-p.at<3600000)
  for(const [id,p] of Object.entries(s.nearby)) if(now-p.at>120000) delete s.nearby[id]
  if (s.settings.relayUntil<=now) { s.settings.relayUntil=0; s.carry=[] }
  if (s.settings.discoverUntil<=now) s.settings.discoverUntil=0
  for (const m of s.messages) {
    for (const r of m.routes||[]) {
      if (r.stage==='waiting' && r.due<=now && (r.lastAttempt ||
          (!s.settings.retry && r.attempts.every((n,i)=>n>0 || r.heard[i])))) {
        r.stage='paused'
        if (r.mode!==undefined) remember(s.peers[r.peer],r.mode,'misses',now)
      }
      if (!cancelled(r) && now-m.at>86400000) r.stage='paused'
    }
  }
  // Prefer dropping old, completed entries. Never silently discard an outbox.
  while (s.messages.length>600) {
    const i=s.messages.findIndex(m=>!m.routes || m.routes.every(cancelled))
    if (i<0) throw new Error('В очереди слишком много сообщений. Завершите или отмените старые отправки.')
    s.messages.splice(i,1)
  }
}
export function rememberFrame(peer,seq,record) {
  if(seq>peer.top) {
    peer.top=seq
    if (seq>4096) for (const k of Object.keys(peer.seen)) if (Number(k)<=seq-4096) delete peer.seen[k]
  }
  peer.seen[seq]=record
}

export function control(s,peer,type,mode,now,opts={}) {
  const back=mode===4 && s.settings.profile!=='audible' ? 0 :
    quietOnly(mode)||mode===4 ? mode : bestMode(peer,now)
  const delay=type===PART ? 340 : 210
  const obj={ key:jobId(), peer:peer.id, type, mode:back, due:now+delay, expires:now+180000,...opts }
  s.controls.push(obj)
  if (s.controls.length>180) s.controls.shift()
  return obj
}
export function receipt(s,peer,first,mode,now,read=false,relay=false) {
  const type=read?READ:ACK
  if (read) {
    // A read receipt also proves delivery. Avoid a second acoustic round trip.
    for (const c of s.controls) if (!c.wire && c.peer===peer.id && c.type===ACK && !!c.relay===relay)
      c.ids=c.ids.filter(id=>id!==first)
    s.controls=s.controls.filter(c=>c.type!==ACK || c.ids.length)
  }
  s.controls=s.controls.filter(c=>!(c.peer===peer.id && c.type===PART && c.first===first))
  if (s.controls.some(c=>c.peer===peer.id && !!c.relay===relay && c.ids?.includes(first) &&
      (c.type===type || (!read && c.type===READ)))) return
  const batch=s.controls.find(c=>c.peer===peer.id && !!c.relay===relay && c.type===type && !c.wire && c.ids.length<6)
    || control(s,peer,type,mode,now,{ ids:[],relay })
  batch.ids.push(first)
}
export function partialReceipt(s,peer,partial,mode,now,relay=false) {
  const window=partial.last<152 ? 0 : 152
  const bits=new Uint8Array(19)
  for (let i=0;i<152;i++) if (partial.parts[window+i]) bits[i>>3] |= 1<<(i&7)
  const current=s.controls.find(c=>!c.wire && c.type===PART && c.peer===peer.id && c.first===partial.first &&
    c.window===window && !!c.relay===relay) || control(s,peer,PART,mode,now,{first:partial.first,window,relay})
  current.data=b64(concat(u32(partial.first),[window],bits))
  current.due=now+340
}

export async function sealControl(c,peer,keys) {
  if (!c.wire) {
    const data=c.ids ? concat(...c.ids.map(u32)) : bin(c.data,24)
    const raw=await seal(keys.send,++peer.tx,single(c.type,data))
    c.wire=b64(raw)
    c.seq=peer.tx
  }
  return c.wire
}
export function handleControl(s,peer,seq,packet,meta,now) {
  const { type,data }=packet
  if (type===ACK || type===READ) {
    check(data.length && data.length%4===0)
    for (let i=0; i<data.length; i+=4) {
      const first=number(data,i)
      for (const msg of s.messages) {
        const route=msg.routes?.find(r=>r.peer===peer.id && r.first===first)
        if (!route) continue
        if (!delivered(route)) {
          route.ackAt=now
          if (route.sentAt && meta.source==='sound' && route.mode!==undefined)
            remember(peer,route.mode,'ok',now)
          route.receivedVia=meta.source
        }
        if (type===READ) { route.stage='read'; route.readAt ||= now }
        else if (route.stage!=='read') route.stage='delivered'
      }
    }
  } else if (type===PART) {
    check(data.length===24 && (data[4]===0 || data[4]===152))
    const first=number(data)
    for (const msg of s.messages) {
      const route=msg.routes?.find(r=>r.peer===peer.id && r.first===first)
      if (!route || cancelled(route)) continue
      for(let i=0; i<152 && i+data[4]<route.wires.length; i++) {
        if (data[5+(i>>3)]&(1<<(i&7))) route.heard[i+data[4]]=true
      }
      // Even if all parts were reported, only an end-to-end ACK counts.
      if (route.heard.every(Boolean)) route.heard[route.wires.length-1]=false
      route.due=now+120
    }
  } else if (type===PING) {
    check(data.length===1 && quietOnly(data[0]))
    if (meta.source!=='sound') return
    const reply=peer.calibrated?.mode ?? data[0]
    control(s,peer,PONG,reply,now,{ data:b64(concat(u32(seq),[data[0],meta.quality||0])) })
  } else if (type===PONG) {
    check(data.length===6 && quietOnly(data[4]) && data[5]<=100)
    if (meta.source!=='sound' || s.probe?.peer!==peer.id) return
    const row=s.probe.rows.find(r=>r.seq===number(data))
    if (row && row.mode===data[4] && row.status!=='ok') {
      row.status='ok'
      row.at=now
      row.rtt=Math.max(0,now-row.start)
      row.quality=data[5]
      row.returnMode=meta.mode
      row.returnQuality=meta.quality
      remember(peer,row.mode,'ok',now,row)
      updateCalibration(s,now)
    }
  } else throw new Error('Неизвестный ответ')
}
export function updateCalibration(s,now) {
  const probe=s.probe
  if (!probe) return
  const peer=known(s,probe.peer)
  for (const row of probe.rows) if (row.status==='waiting' && row.deadline<=now) {
    row.status='miss'
    remember(peer,row.mode,'misses',now)
  }
  if (!probe.finished && probe.rows.every(r=>['ok','miss'].includes(r.status))) {
    probe.finished=now
    const scores=[0,1,2,3].map(mode=>{
      const rows=probe.rows.filter(r=>r.mode===mode)
      const good=rows.filter(r=>r.status==='ok')
      return { mode, rate:good.length/(rows.length||1), good:good.length }
    }).filter(row=>row.good).sort((a,b)=>b.rate-a.rate || profiles[a.mode].ms-profiles[b.mode].ms)
    if (scores.length) {
      probe.winner=scores[0].mode
      peer.calibrated={mode:probe.winner,at:now}
    }
    s.tests.unshift(JSON.parse(JSON.stringify(probe)))
    s.tests.length=Math.min(60,s.tests.length)
  }
}
export function startTest(s,id,distance,repeat,now) {
  const peer=known(s,id)
  check([1,3,5].includes(repeat))
  s.controls=s.controls.filter(c=>c.type!==PING)
  const rows=[]
  for(let i=0;i<repeat;i++) for(const mode of [0,1,2,3]) {
    const c=control(s,peer,PING,mode,now,{ due:now,data:b64(Uint8Array.of(mode)),expires:now+600000 })
    rows.push({mode,key:c.key,status:'queued'})
  }
  s.probe={peer:id,distance,started:now,rows}
}

export function newRoute(peer,first,wires,method,now) {
  return {peer, first, wires, method, due:now, stage:method==='sound'?'queued':'ready',
    attempts:wires.map(()=>0), heard:wires.map(()=>false)}
}
export function nextIndex(r) {
  let index=-1
  for (let i=0;i<r.wires.length;i++) if (!r.heard[i] && (index<0 || r.attempts[i]<r.attempts[index])) index=i
  return index
}
export function plan(s,now) {
  // A just-composed message goes ahead of every deferred service frame.
  // Limit each burst to six frames, then leave a slot for selective ACKs.
  let retry, fresh
  for (const msg of s.messages) {
    if (isExpired(msg,now)) continue
    for(const r of msg.routes||[]) {
      if (!['queued','waiting'].includes(r.stage) || r.lastAttempt || r.due>now) continue
      const index=nextIndex(r)
      if (index<0) continue
      const attempts=r.attempts[index], peer=known(s,r.peer)
      const mode=selectMode(peer,s.settings.profile,attempts,now)
      const job={kind:'data',id:msg.id, route:r, index, mode, fresh:!attempts, priority:msg.priority||msg.at}
      if (!attempts) {
        if (!fresh || job.priority>fresh.priority) fresh=job
      } else if (!retry || r.due<retry.route.due) retry=job
    }
  }
  if (fresh) return fresh
  const eligible=c=>c.due<=now && !isExpired(c,now)
  const reply=s.controls.find(c=>c.type!==PING && eligible(c))
  if (reply) return {kind:'control',task:reply,mode:reply.mode}
  if (retry && s.settings.retry) return retry
  const ping=s.controls.find(c=>c.type===PING && eligible(c))
  if (ping && !s.probe?.rows.some(r=>r.status==='waiting' && r.deadline>now))
    return {kind:'control',task:ping,mode:ping.mode}
  if (s.settings.relayUntil>now) {
    const relay=s.carry.find(c=>c.due<=now && !isExpired(c,now) && c.tries<3)
    if (relay) return {kind:'relay',task:relay,mode:relay.mode}
  }
  if (s.settings.discoverUntil>now && s.discoveryDue<=now) return {kind:'discover',mode:1}
  return null
}

export function dataSent(s,tx,now) {
  const msg=s.messages.find(m=>m.id===tx.id)
  const r=msg?.routes?.find(r=>r.peer===tx.peer && r.first===tx.first)
  if (!r || cancelled(r) || r.generation!==tx.generation) return
  const peer=known(s,r.peer)
  if (r.attempts[tx.index]>0) remember(peer,r.mode,'misses',now)
  r.attempts[tx.index]++
  r.sentAt=now
  r.started ||= tx.start
  r.mode=tx.mode
  r.stage='waiting'
  remember(peer,r.mode,'attempts',now)
  const idx=nextIndex(r)
  r.run=(r.run||0)+1
  const turn = r.run>=6 || idx<0 || r.attempts[idx]>=r.attempts[tx.index]
  const max=s.settings.profile==='range' ? 4 : 3
  if (idx<0 || r.attempts[idx]>=max || (!s.settings.retry && r.attempts[idx]>0)) {
    r.lastAttempt=true
    r.due=now+timeout(tx.mode)+(r.viaRelay ? 6000 : 0)
  } else if (turn) {
    r.due=now+timeout(tx.mode)+(r.viaRelay ? 6000 : 0)+Math.floor(Math.random()*185)
    r.run=0
  } else r.due=now+65
}
