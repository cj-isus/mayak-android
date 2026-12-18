import { b64, bin, check, cleanName, concat, fitName, idOf, number, sha, short, text, u16, u32, utf } from './bytes.mjs'

const curve = { name:'ECDH', namedCurve:'P-256' }
const label = utf('Mayak/2/session/P-256/HKDF-SHA-256/AES-256-GCM')
const invitePrefix = 'M2.K.'
const qrPrefix = 'M2.D.'
export async function identity(name) {
  const pair = await crypto.subtle.generateKey(curve,true,['deriveBits'])
  const pub = new Uint8Array(await crypto.subtle.exportKey('raw',pair.publicKey))
  const priv = new Uint8Array(await crypto.subtle.exportKey('pkcs8',pair.privateKey))
  return { id:await idOf(pub), label:cleanName(name,'Маяк'), pub:b64(pub), secret:b64(priv) }
}
export function card(me, max=96) {
  const name = fitName(me.label,max)
  return concat(bin(me.pub,65), [name.length], name)
}
export async function parseCard(raw) {
  check(raw.length>=66 && raw[0]===4 && raw.length===66+raw[65] && raw[65]<=96,'Это не карточка «Маяка 2»')
  const pub=raw.slice(0,65)
  await crypto.subtle.importKey('raw',pub,curve,false,[])
  return { id:await idOf(pub), pub:b64(pub), label:cleanName(text(raw.subarray(66))) }
}
export const invitation = me => invitePrefix+b64(card(me))
export function guestAddress(raw,me) {
  let url
  try {url=new URL(raw)} catch {throw new Error('Проверьте адрес гостевой страницы')}
  check(url.protocol==='https:' && !url.username && !url.password && !url.search && !url.hash &&
      url.href.length<=360 && url.hostname!=='appassets.androidplatform.net',
      'Укажите HTTPS-страницу «Маяка» без пароля, параметров и фрагмента')
  url.hash=invitation(me)
  return url.href
}
export const qrData = wires => qrPrefix+wires.join('')
export async function readCode(value) {
  check(typeof value==='string' && value.length<=3000,'Слишком большой код')
  const s=value.trim()
  if (s.startsWith(invitePrefix)) return { peer:await parseCard(bin(s.slice(invitePrefix.length),162)) }
  check(s.startsWith(qrPrefix),'Ожидается код «Маяка 2»')
  const data=bin(s.slice(qrPrefix.length),48*32)
  check(data.length && data.length%48===0)
  const wires=[]
  for(let i=0;i<data.length;i+=48) wires.push(data.slice(i,i+48))
  return { wires }
}

// The direction is part of HKDF info. The 64-bit nonce prefix is per key,
// followed by an atomically reserved sequence, never a wall-clock timestamp.
// Keys are static per verified pair. This version has no forward secrecy.
export async function pairKeys(me, peer) {
  const local=bin(me.pub,65), remote=bin(peer.pub,65)
  check(me.pub!==peer.pub,'Это ваш код. Покажите его на втором устройстве.')
  check(await idOf(remote)===peer.id && await idOf(local)===me.id)
  const priv=await crypto.subtle.importKey('pkcs8',bin(me.secret,256),curve,false,['deriveBits'])
  const pub=await crypto.subtle.importKey('raw',remote,curve,false,[])
  const secret=await crypto.subtle.deriveBits({ name:curve.name,public:pub },priv,256)
  const base=await crypto.subtle.importKey('raw',secret,'HKDF',false,['deriveBits'])
  new Uint8Array(secret).fill(0)
  const first=me.pub<peer.pub
  const salt=await sha(first ? concat(label,local,remote) : concat(label,remote,local))
  async function material(context, length) {
    return new Uint8Array(await crypto.subtle.deriveBits({
      name:'HKDF', hash:'SHA-256', salt, info:utf('Mayak2/'+context)
    },base,length*8))
  }
  async function direction(n,usage) {
    const raw=await material('traffic/'+n,42)
    const key=await crypto.subtle.importKey('raw',raw.subarray(0,32),'AES-GCM',false,[usage])
    raw.fill(0,0,32)
    return { key, prefix:raw.slice(32,40), hint:short(raw,40)%65520 }
  }
  const [send,receive,code]=await Promise.all([
    direction(first?0:1,'encrypt'), direction(first?1:0,'decrypt'), material('verify',8)
  ])
  return { send,receive, code:[0,2,4,6].map(i=>String(short(code,i)%10000).padStart(4,'0')).join(' ') }
}
function gcm(keys,header,tiny) {
  // The shortened length is authenticated separately. Both variants keep
  // a complete 128-bit tag, the same monotonic counter and direction key.
  return { name:'AES-GCM',iv:concat(keys.prefix,header.subarray(2)),
    additionalData:tiny?concat(header,[32]):header,tagLength:128 }
}
export const compact = wire => wire.length===48 && short(wire)<65520 && wire.subarray(32).every(x=>x===0)
export async function seal(keys, sequence, clear) {
  check(clear.length===26 && Number.isInteger(sequence) && sequence>0 && sequence<=0xffffffff,
    'Исчерпан счётчик контакта. Создайте новый профиль.')
  const header=concat(u16(keys.hint),u32(sequence))
  const tiny=clear[0]===255 && (clear[1]&31)<=8
  const result=await crypto.subtle.encrypt(gcm(keys,header,tiny),keys.key,tiny?clear.subarray(0,10):clear)
  const wire=new Uint8Array(48)
  wire.set(header)
  wire.set(new Uint8Array(result),6)
  return wire
}
export async function open(keys, wire) {
  check(wire.length===48 && short(wire)===keys.hint && number(wire,2)>0)
  const tiny=compact(wire)
  const plain=await crypto.subtle.decrypt(gcm(keys,wire.subarray(0,6),tiny),keys.key,wire.subarray(6,tiny?32:48))
  const clear=new Uint8Array(26)
  clear.set(new Uint8Array(plain))
  if(tiny) check(clear[0]===255 && (clear[1]&31)<=8)
  return clear
}
