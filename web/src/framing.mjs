import {
  b64, bin, check, cleanName, concat, crc32, fitName, idOf, number, packText, random,
  safeFile, short, text, u16, u32, unpackText, utf
} from './bytes.mjs'
import { card, parseCard } from './security.mjs'

export const UTF = 0, CP = 1, ACK = 2, READ = 3, PART = 4, PING = 5, PONG = 6, EXT = 7
export const MAX_PARTS = 255, MAX_GROUP = 6
const F_CP=1, F_FILE=2, F_REPLY=4, F_TTL=8, F_GROUP=16
export const seconds = ms => Math.floor(ms/1000)
export const isExpired = (o, now) => !!o.expires && o.expires<=now

export function single(type, data) {
  check(type>=0 && type<=7 && data.length<=24)
  const frame=random(26)
  frame[0]=255
  frame[1]=type*32+data.length
  frame.set(data,2)
  return frame
}
export function unpack(frame,seq) {
  check(frame.length===26)
  if (frame[0]===255) {
    const n=frame[1]&31
    check(n<=24)
    return { type:frame[1]>>>5, data:frame.slice(2,2+n), first:seq, total:1, index:0 }
  }
  const index=frame[0], total=frame[1], first=seq-index
  check(total>1 && index<total && first>0 && first+total<=0x100000000)
  return { type:EXT, data:frame.slice(2), first, index, total }
}
export async function makeGroup(label,members) {
  const people=[...new Set(members)].sort()
  check(people.length>=3 && people.length<=MAX_GROUP && people.every(id=>bin(id,8).length===8),
    'Выберите от двух до пяти контактов')
  const name=cleanName(text(fitName(label,40)),'Группа')
  const id='g-'+await idOf(concat(utf('Mayak/2/group'),[people.length],...people.map(p=>bin(p,8)),utf(name)))
  return { id,label:name,members:people }
}
export function prepare(message) {
  const { file,reply,expires,group }=message
  const body=file ? { data:bin(file.content,6000), cp:false } : packText(message.text)
  check(body.data.length>0, 'Пустое сообщение')
  if (!file && !reply && !expires && !group && body.data.length<=24) {
    return { type:body.cp?CP:UTF, data:body.data, count:1 }
  }
  const flags=Number(body.cp) | (file?F_FILE:0) | (reply?F_REPLY:0) |
    (expires?F_TTL:0) | (group?F_GROUP:0)
  const parts=[[flags],u16(body.data.length)]
  if (reply) {
    const key=bin(reply,8)
    check(key.length===8)
    parts.push(key)
  }
  if (expires) parts.push(u32(seconds(expires)))
  if (group) {
    const title=utf(group.label)
    parts.push(bin(message.groupToken,8),[group.members.length,title.length],title,
      ...group.members.map(id=>bin(id,8)))
  }
  if (file) {
    const filename=fitName(safeFile(file.name),85)
    parts.push([filename.length],filename)
  }
  parts.push(body.data)
  const data=concat(...parts)
  const count=Math.ceil(data.length/24)
  check(count<=MAX_PARTS,'Для одного сообщения слишком много данных. Разделите его или отправьте через обычный QR.')
  return { type:EXT,data,count }
}
export function frameList(prepared) {
  const { count,type,data }=prepared
  if (count===1) return [single(type,data)]
  return Array.from({length:count}, (_,i)=>{
    const part=random(26)
    part[0]=i
    part[1]=count
    part.set(data.subarray(24*i,24*(i+1)),2)
    return part
  })
}
export async function describe(type, data, sender, me) {
  if (type===UTF || type===CP) {
    check(data.length)
    return { text:unpackText(data,type===CP) }
  }
  check(type===EXT && data.length>=3)
  const flags=data[0], len=short(data,1)
  check(!(flags&~31) && len>0 && !((flags&F_FILE) && (flags&F_CP)))
  const out={}
  let offset=3
  const take=n=>{
    check(n>0 && offset+n<=data.length)
    const b=data.subarray(offset,offset+n)
    offset+=n
    return b
  }
  if (flags&F_REPLY) out.reply=b64(take(8))
  if (flags&F_TTL) {
    out.expires=number(take(4))*1000
    check(out.expires>0)
  }
  if (flags&F_GROUP) {
    out.groupToken=b64(take(8))
    const [count,size]=take(2)
    check(count>=3 && count<=MAX_GROUP && size<=40)
    const title=text(take(size))
    const members=Array.from({ length:count },()=>b64(take(8)))
    check(members.includes(sender) && members.includes(me) && new Set(members).size===count)
    out.group=await makeGroup(title,members)
  }
  if (flags&F_FILE) {
    const n=take(1)[0]
    check(n<=85)
    out.file={ name:safeFile(text(take(n))),content:b64(take(len)) }
  } else out.text=unpackText(take(len),flags&F_CP)
  check(data.length-offset<24)
  return out
}

// Unencrypted service envelopes are allowed only for explicit discovery and
// one-hop carry. CRC detects noise, NOT identity. A relay never has the key.
export const CARD=65534, CARRY=65533, HELD=65532
const MAX_DELAY=15*60*1000
function split(kind, action, content) {
  const bytes=new Uint8Array(80)
  bytes.set(content)
  const crc=u32(crc32(concat(u16(kind),[action],bytes)))
  return [0,1].map(i=>concat(u16(kind),[i,action],crc,bytes.subarray(i*40,i*40+40)))
}
export const hello = me => split(CARD,0,card(me,14))
export function relayPair(wire,expires,hop=0,response=false) {
  check(wire.length===48 && short(wire)<65520 && (hop===0 || hop===1))
  return split(CARRY,hop+(response?2:0),concat(u32(seconds(expires)),wire))
}
export const relayExpiry = (now,deadline) => Math.min(now+MAX_DELAY,deadline||Infinity)
export function held(key) {
  const raw=concat(u16(HELD),bin(key,8),random(34))
  return concat(raw,u32(crc32(raw)))
}
export class Envelopes {
  pending=new Map()
  async accept(wire,now) {
    const kind=short(wire)
    check(wire.length===48)
    if (kind===HELD) {
      check(crc32(wire.subarray(0,44))===number(wire,44))
      return { kind, id:b64(wire.subarray(2,10)) }
    }
    const index=wire[2], action=wire[3]
    check(index<=1 && ((kind===CARD && action===0) || (kind===CARRY && action<=3)))
    const key=kind+'-'+action+'-'+number(wire,4)
    for (const [k,v] of this.pending) if (now-v.time>45000) this.pending.delete(k)
    const obj=this.pending.get(key)||{ parts:[],time:now }
    obj.parts[index]=wire.slice(8)
    if (!obj.parts[0] || !obj.parts[1]) {
      this.pending.set(key,obj)
      if (this.pending.size>32) this.pending.delete(this.pending.keys().next().value)
      return null
    }
    this.pending.delete(key)
    const content=concat(...obj.parts)
    check(number(wire,4)===crc32(concat(u16(kind),[action],content)))
    if (kind===CARD) return { kind,peer:await parseCard(content.subarray(0,66+content[65])) }
    const expires=number(content)*1000, inner=content.slice(4,52)
    check(short(inner)<65520 && expires>now && expires<=now+MAX_DELAY+30000)
    return { kind,expires,wire:inner,id:await idOf(inner),hop:action&1,response:!!(action&2) }
  }
}
