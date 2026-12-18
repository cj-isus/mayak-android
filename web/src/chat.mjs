import { b64,bin,check,cleanName,idOf,random } from './bytes.mjs'
import { identity,pairKeys,seal } from './security.mjs'
import {
  ACK,READ,PING,Envelopes,frameList,hello,held,makeGroup,prepare,relayExpiry,relayPair,isExpired
} from './framing.mjs'
import {
  dataSent,delivered,jobId,known,newPeer,newRoute,plan,prune,receipt,
  sealControl,startTest,updateCalibration
} from './delivery.mjs'
import { policy,profiles,remember } from './profiles.mjs'
import { receive } from './incoming.mjs'

const clone = o=>JSON.parse(JSON.stringify(o))
const skip = Symbol('unchanged')
const defaults = () => ({
  profile:'auto', peak:0, read:false, retry:true, discoverUntil:0, relayUntil:0, ttl:0, eco:false,
  background:0, detail:true, theme:'dark'
})
const methods=['sound','qr','music','relay']
const initial = async () => {
  const me=await identity('Маяк')
  me.label+=' '+me.id.slice(-4)
  return {rev:0,version:2,me,settings:defaults(),peers:{},groups:{},
    messages:[],partials:[],controls:[],tests:[],carry:[],nearby:{},discoveryDue:0}
}

export class Chat {
  static async create(vault,{ now=Date.now,onChange=()=>{} }={}) {
    const s=vault.value||await initial()
    check(s.version===2,'Эта история создана более новой версией приложения.')
    const chat=new Chat(s,vault,now,onChange)
    await chat.change(s=>{
      s.settings={...defaults(),...s.settings}
      // Audible output and presence are consented to per session. A process
      // restart cannot by itself resume either, or enable background capture.
      if (s.settings.profile==='audible') s.settings.profile='auto'
      s.settings.discoverUntil=0
      s.settings.background=0
      s.nearby={}
      if (s.probe && !s.probe.finished) {
        s.controls=s.controls.filter(c=>c.type!==PING)
        s.probe=null
      }
    })
    return chat
  }
  constructor(s,vault,now,onChange) {
    this.state=s
    this.vault=vault
    this.now=now
    this.onChange=onChange
    this.envelopes=new Envelopes()
    this.keys=new Map()
    this.serial=Promise.resolve()
  }
  // Serialize all mutations, including asynchronous WebCrypto. Nothing is
  // exposed to the transmitter until the counter AND ciphertext are durable.
  change(fn) {
    const operation=this.serial.then(async()=>{
      const next=clone(this.state)
      const now=this.now()
      prune(next,now)
      const result=await fn(next,now)
      if (result?.[skip]) return result.value
      prune(next,now)
      next.rev++
      await this.vault.save(next)
      this.state=next
      this.onChange(next)
      return result
    })
    this.serial=operation.catch(()=>{})
    return operation
  }
  channel(peer) {
    if (!this.keys.has(peer.pub)) {
      if (this.keys.size>=64) this.keys.delete(this.keys.keys().next().value)
      this.keys.set(peer.pub,pairKeys(this.state.me,peer))
    }
    return this.keys.get(peer.pub)
  }
  async inspect(peer) { return (await this.channel(peer)).code }
  async verify(peer,code) {
    peer={...peer}
    check(await idOf(bin(peer.pub,65))===peer.id,'Неверная карточка контакта')
    const keys=await this.channel(peer)
    check(code===keys.code,'Коды не совпали')
    return this.change((s)=>{
      const existing=s.peers[peer.id]
      check(!existing || existing.pub===peer.pub,'Ключ этого контакта изменился')
      check(existing || Object.keys(s.peers).length<120,'Слишком много сохранённых ключей')
      s.peers[peer.id]={...newPeer({...peer,label:cleanName(peer.label)},existing),hint:keys.receive.hint}
      delete s.nearby[peer.id]
      return peer.id
    })
  }
  group(label,members) {
    return this.change(async s=>{
      members.forEach(id=>known(s,id))
      const g=await makeGroup(label,[s.me.id,...members])
      s.groups[g.id]=g
      return g.id
    })
  }
  configure(options) {
    return this.change((s,now)=>{
      const next={...s.settings,...options}
      check(Object.prototype.hasOwnProperty.call(policy,next.profile))
      check([0,60,600,3600,86400].includes(next.ttl))
      check([0,5,15,30].includes(next.background))
      check([0,1,2,4,8,12,18].includes(next.peak))
      check([next.read,next.retry,next.eco,next.detail].every(v=>typeof v==='boolean'))
      check(['dark','light','auto'].includes(next.theme))
      if (s.settings.read && !next.read) for (const c of s.controls) if (c.type===READ) {
        c.type=ACK
        delete c.wire
      }
      if (!next.discoverUntil) s.nearby={}
      if (options.name!==undefined) s.me.label=cleanName(options.name,'Маяк')
      delete next.name
      s.settings=next
      if (options.discoverUntil>now) s.discoveryDue=now+Math.floor(Math.random()*1250)
    })
  }
  compose(chat,body,method='sound') {
    return this.change(async (s,now)=>{
      check(methods.includes(method))
      const group=s.groups[chat]
      const recipients=(group?.members||[chat]).filter(id=>id!==s.me.id)
      check(recipients.length>0 && (recipients.length===1 || method==='sound'),
        'Для групп используется адресная отправка звуком')
      const ttl=body.ttl ?? s.settings.ttl
      check([0,60,600,3600,86400].includes(ttl))
      if (body.reply) check(s.messages.some(m=>m.chat===chat && m.id===body.reply),'Сообщение для ответа уже удалено')
      const msg={chat,from:s.me.id,at:now,priority:now,text:body.text,file:body.file,
        reply:body.reply,expires:ttl?now+ttl*1000:0,routes:[]}
      const token=group ? b64(random(8)) : null
      const prepared=prepare({...msg,group,groupToken:token})
      if (method==='music') check(prepared.count<=22,'Для музыки доступно до 22 пакетов')
      if (method==='relay') check(prepared.count<=12,'Для передачи через посредника сократите сообщение')
      const frames=frameList(prepared)
      for (const id of recipients) {
        const peer=known(s,id), key=(await this.channel(peer)).send
        const first=peer.tx+1
        peer.tx+=frames.length
        const wires=await Promise.all(frames.map((frame,i)=>seal(key,first+i,frame)))
        const route=newRoute(id,first,wires.map(b64),method,now)
        if (method==='relay') {
          route.viaRelay=true
          route.relayIds=await Promise.all(wires.map(idOf))
          route.relayUntil=relayExpiry(now,msg.expires)
          route.stage='queued'
        }
        msg.routes.push(route)
        msg.id=token||await idOf(wires[0])
      }
      s.messages.push(msg)
      return msg.id
    })
  }
  receive(wire,meta={}) {
    const source=meta.source||'sound'
    return this.change(async (s,now)=>{
      let event
      try {
        event=await receive(s,wire,{...meta,source},now,peer=>this.channel(peer),this.envelopes)
      } catch(error) {
        // A corrupt frame from the microphone must not pause outgoing traffic.
        // Vault failures occur outside this callback and still fail closed.
        if (source!=='sound') throw error
        return { [skip]:true,value:{status:'unverified'} }
      }
      if (['ignored','unverified','partial-service','stale','full'].includes(event.status) ||
        (event.status==='duplicate'&&!event.echo)) return { [skip]:true,value:event }
      return event
    })
  }
  markRead(chat,visibleIds) {
    return this.change((s,now)=>{
      let changed=false
      for(const m of s.messages) {
        if (m.chat!==chat || m.from===s.me.id || m.viewed || !visibleIds.includes(m.id)) continue
        m.viewed=now
        changed=true
        const peer=known(s,m.from)
        if (s.settings.read) {
          receipt(s,peer,m.first,m.mode,now,true,m.via==='relay')
          for(let n=0;n<m.total;n++) if(peer.seen[m.first+n]) peer.seen[m.first+n].read=true
        }
      }
      if (!changed) return {[skip]:true}
    })
  }
  retry(id) {
    return this.change((s,now)=>{
      const m=s.messages.find(m=>m.id===id)
      check(m?.routes?.length)
      m.priority=now
      for (const r of m.routes) if (!delivered(r)) {
        r.attempts.fill(0)
        r.lastAttempt=false
        r.due=now
        r.stage='queued'
        r.run=0
        r.generation=jobId()
        if(r.viaRelay) r.relayUntil=relayExpiry(now,m.expires)
      }
    })
  }
  stop(id) {
    return this.change(s=>{
      const msg=s.messages.find(m=>m.id===id)
      for (const r of msg?.routes||[]) if (!delivered(r)) r.stage='stopped'
    })
  }
  remove(id) {
    return this.change(s=>{ s.messages=s.messages.filter(m=>m.id!==id) })
  }
  forget(id) {
    return this.change(s=>{
      const peer=known(s,id)
      // Tombstones deliberately preserve sequence high-water marks. Pairing
      // the same identity again must not roll back an AES-GCM nonce.
      peer.verified=false
      peer.label=''
      peer.seen=Object.fromEntries(Object.keys(peer.seen).map(k=>[k,{done:true,control:true}]))
      s.messages=s.messages.filter(m=>m.chat!==id && m.from!==id)
      for(const m of s.messages) if (m.routes) m.routes=m.routes.filter(r=>r.peer!==id)
      s.partials=s.partials.filter(p=>p.peer!==id)
      s.controls=s.controls.filter(c=>c.peer!==id)
      if(s.probe?.peer===id) s.probe=null
      s.tests=s.tests.filter(t=>t.peer!==id)
      delete s.nearby[id]
      this.keys.delete(peer.pub)
    })
  }
  clearHistory(chat) {
    return this.change(s=>{s.messages=s.messages.filter(m=>m.chat!==chat)})
  }
  startProbe(id,distance,repeat=1) {
    return this.change((s,now)=>startTest(s,id,cleanName(distance,'Рядом'),repeat,now))
  }
  stopProbe() {
    return this.change(s=>{s.probe=null;s.controls=s.controls.filter(c=>c.type!==PING)})
  }
  tick() {
    const s=this.state, now=this.now()
    const due=s.probe?.rows.some(r=>r.status==='waiting' && r.deadline<=now)
    const settling=s.messages.some(m=>m.routes?.some(r=>r.stage==='waiting' && r.due<=now &&
      (r.lastAttempt || (!s.settings.retry && r.attempts.every((n,i)=>n>0||r.heard[i])))))
    if (!due && !settling && !s.messages.some(m=>isExpired(m,now)) && !s.controls.some(c=>isExpired(c,now)) &&
        !s.carry.some(r=>isExpired(r,now)) && ![s.settings.relayUntil,s.settings.discoverUntil].some(t=>t && t<=now) &&
        !s.partials.some(p=>now-p.at>=3600000) && !Object.values(s.nearby).some(p=>now-p.at>120000))
      return Promise.resolve()
    return this.change((s,now)=>updateCalibration(s,now))
  }
  async answerCode(id) {
    return this.change(async (s,now)=>{
      const m=s.messages.find(m=>m.id===id)
      check(m && m.from!==s.me.id)
      const peer=known(s,m.from)
      receipt(s,peer,m.first,m.mode,now,!!m.viewed && s.settings.read)
      const task=s.controls.find(c=>c.peer===peer.id && c.ids?.includes(m.first) && !c.relay)
      return sealControl(task,peer,await this.channel(peer))
    })
  }
  async next() {
    await this.serial
    const now=this.now()
    if (!plan(this.state,now)) return null
    return this.change(async (s,at)=>{
      const job=plan(s,at)
      if (!job) return {[skip]:true,value:null}
      const {kind,task,route:r,index,id}=job
      let mode=job.mode
      if (mode===4 && s.settings.profile!=='audible') mode=0
      const tx={ kind,mode,start:at,token:jobId(),fresh:!!job.fresh }
      if (kind==='data') {
        const wire=r.wires[index]
        if (r.viaRelay && r.relayUntil<=at) {
          r.stage='paused'
          return null
        }
        tx.wires=r.viaRelay ? relayPair(bin(wire),r.relayUntil).map(b64) : [wire]
        Object.assign(tx,{ id,peer:r.peer,first:r.first,index,total:r.wires.length,generation:r.generation,
          attempt:r.attempts[index]+1 })
      } else if (kind==='control') {
        const peer=known(s,task.peer)
        const wire=await sealControl(task,peer,await this.channel(peer))
        tx.wires=task.relay ? relayPair(bin(wire),relayExpiry(at),0,true).map(b64) : [wire]
        Object.assign(tx,{type:task.type, key:task.key,peer:peer.id})
        if (task.type===PING) {
          const row=s.probe?.rows.find(r=>r.key===task.key)
          check(row)
          Object.assign(row,{seq:task.seq,start:at})
        }
        return tx
      } else if (kind==='discover') {
        tx.wires=hello(s.me).map(b64)
      } else {
        tx.key=task.id
        tx.announce=!task.announced
        tx.wires=tx.announce ? [b64(held(task.id))] :
          relayPair(bin(task.wire),task.expires,1,task.response).map(b64)
      }
      return {[skip]:true,value:tx}
    })
  }
  sent(tx) {
    return this.change((s,now)=>{
      if(tx.kind==='data') dataSent(s,tx,now)
      else if(tx.kind==='discover') s.discoveryDue=now+12000+Math.floor(Math.random()*2500)
      else if(tx.kind==='control') {
        s.controls=s.controls.filter(c=>c.key!==tx.key)
        if(tx.type===PING) {
          const row=s.probe?.rows.find(r=>r.key===tx.key)
          if (row && row.status!=='ok') {
            row.status='waiting'
            row.deadline=now+Math.max(profiles[row.mode].ms,profiles[s.peers[tx.peer].calibrated?.mode??row.mode].ms)+1100
            remember(s.peers[tx.peer],row.mode,'attempts',now)
          }
        }
      } else if(tx.kind==='relay') {
        const c=s.carry.find(c=>c.id===tx.key)
        if (!c) return
        if(tx.announce) c.announced=true
        else c.tries++
        c.due=now+(tx.announce ? 360 : 10000)
      }
    })
  }
}
