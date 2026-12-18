import { b64,bin,check,concat,idOf,number,short } from './bytes.mjs'
import { open } from './security.mjs'
import { ACK,CARD,CARRY,HELD,PART,READ,describe,unpack,isExpired } from './framing.mjs'
import { handleControl,partialReceipt,receipt,rememberFrame } from './delivery.mjs'
import { quietOnly,remember } from './profiles.mjs'

async function verify(state, wire, keys) {
  const hint=short(wire)
  for(const peer of Object.values(state.peers)) {
    if (!peer.verified || peer.hint!==hint) continue
    const channel=await keys(peer)
    try { return { peer,clear:await open(channel.receive,wire) } }
    catch { /* hint collisions and RF bit errors are not authentication */ }
  }
  return null
}

async function service(state, envelope, meta, now) {
  if (!envelope) return { status:'partial-service' }
  if (envelope.kind===CARD) {
    const p=envelope.peer
    if (p.id===state.me.id || state.settings.discoverUntil<=now) return {status:'ignored'}
    state.nearby[p.id]={...p,at:now,quality:meta.quality,mode:meta.mode}
    if(Object.keys(state.nearby).length>20) delete state.nearby[Object.keys(state.nearby)[0]]
    return { status:'nearby',peer:p }
  }
  if (envelope.kind===HELD) {
    for(const m of state.messages) for(const r of m.routes||[]) {
      if (r.viaRelay && r.relayIds?.includes(envelope.id)) {
        r.heldAt=now
        return { status:'held',id:m.id }
      }
    }
    return {status:'ignored'}
  }
  if (envelope.kind===CARRY && state.settings.relayUntil>now) {
    if (state.carry.some(c=>c.id===envelope.id)) return {status:'ignored'}
    if (state.carry.length>=48) return {status:'full'}
    const { id,expires,response,wire }=envelope
    state.carry.push({id,expires,response,wire:b64(wire),mode:quietOnly(meta.mode)?meta.mode:1,
      due:now+400,tries:0,announced:false})
    return {status:'stored'}
  }
  return {status:'ignored'}
}

export async function receive(s, input, meta, now, keys, envelopes) {
  check(input instanceof Uint8Array && input.length===48)
  let wire=input
  if (short(wire)>=65520) {
    const env=await envelopes.accept(wire,now)
    if (!env || env.kind!==CARRY || !env.hop) return service(s,env,meta,now)
    wire=env.wire
    meta={...meta,source:'relay',response:env.response}
  }
  const verified=await verify(s,wire,keys)
  if (!verified) return { status:'unverified' }
  const {peer,clear}=verified
  const seq=number(wire,2)
  if (seq<=peer.top-4096) return {status:'stale'}
  const packet=unpack(clear,seq)
  const { first,type,index,total }=packet
  const relay=meta.source==='relay'
  const previous=peer.seen[seq]
  if (previous?.done) {
    // Reply even if the original acknowledgement was lost, but do not append
    // the message a second time or revive deleted/expired content.
    if (!previous.control && !isExpired(previous,now) && now-(previous.echo||0)>1000) {
      receipt(s,peer,previous.first,meta.mode,now,previous.read && s.settings.read,relay)
      previous.echo=now
      return {status:'duplicate',echo:true}
    }
    return {status:'duplicate'}
  }
  if (meta.source==='sound') remember(peer,meta.mode,'incoming',now,meta)
  if (type>=ACK && type<=6) {
    check(!relay || [ACK,READ,PART].includes(type))
    handleControl(s,peer,seq,packet,meta,now)
    rememberFrame(peer,seq,{control:true,done:true})
    return {status:'control',type,peer:peer.id}
  }
  let content=packet.data, key=await idOf(wire)
  if (total>1) {
    let transfer=s.partials.find(p=>p.peer===peer.id && p.first===first)
    if (!transfer) {
      if (s.partials.length>=40) s.partials.shift()
      transfer={ peer:peer.id, first,total,parts:{},at:now }
      s.partials.push(transfer)
    }
    check(transfer.total===total)
    if (index===0) transfer.key=key
    transfer.parts[index]=b64(content)
    transfer.last=index
    transfer.at=now
    const count=Object.keys(transfer.parts).length
    if (count<total) {
      rememberFrame(peer,seq,{ first })
      partialReceipt(s,peer,transfer,meta.mode,now,relay)
      return {status:'partial',peer:peer.id,count,total}
    }
    key=transfer.key
    content=concat(...Array.from({length:total},(_,i)=>bin(transfer.parts[i],24)))
    s.partials=s.partials.filter(p=>p!==transfer)
  }
  const body=await describe(type,content,peer.id,s.me.id)
  for(let i=0;i<total;i++) rememberFrame(peer,first+i,{first,done:true,expires:body.expires})
  if (isExpired(body,now)) {
    s.controls=s.controls.filter(c=>c.peer!==peer.id || c.first!==first)
    return { status:'expired' }
  }
  if (body.group) s.groups[body.group.id]=body.group
  const id=body.groupToken||key
  if (s.messages.some(m=>m.id===id)) return {status:'duplicate'}
  const chat=body.group?.id||peer.id
  const item={ id,chat,from:peer.id,at:now,first,total,
    text:body.text,file:body.file,reply:body.reply,expires:body.expires,
    via:meta.source,mode:meta.mode,quality:meta.quality,offset:meta.offset,combined:meta.combined }
  s.messages.push(item)
  receipt(s,peer,first,meta.mode,now,false,relay)
  return { status:'message',id,chat,peer:peer.id }
}
