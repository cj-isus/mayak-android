export function check(value, error = 'Повреждённые данные') {
  if (!value) throw new Error(error)
}

export const random = n => crypto.getRandomValues(new Uint8Array(n))
export const utf = value => new TextEncoder().encode(value)
export const text = bytes => new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)
export const concat = (...parts) => {
  const b = new Uint8Array(parts.reduce((n, p) => n+p.length,0))
  let at=0
  for (const p of parts) { b.set(p,at); at+=p.length }
  return b
}
export function b64(bytes) {
  let s=''
  for (let i=0; i<bytes.length; i+=8192) s+=String.fromCharCode(...bytes.subarray(i,i+8192))
  return btoa(s).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'')
}
export function bin(s, limit = 1<<24) {
  check(typeof s === 'string' && s.length <= Math.ceil(limit*4/3) && /^[a-zA-Z0-9_-]*$/.test(s))
  const raw=atob(s.replace(/-/g,'+').replace(/_/g,'/'))
  const data=Uint8Array.from(raw, c => c.charCodeAt(0))
  check(data.length<=limit && b64(data)===s)
  return data
}
export const sha = async data => new Uint8Array(await crypto.subtle.digest('SHA-256', data))
export const idOf = async data => b64((await sha(data)).slice(0,8))
export const u16 = n => Uint8Array.of(n>>>8,n)
export const u32 = n => Uint8Array.of(n>>>24,n>>>16,n>>>8,n)
export const number = (b, i=0) => new DataView(b.buffer,b.byteOffset,b.byteLength).getUint32(i)
export const short = (b, i=0) => (b[i]<<8)|b[i+1]
export function crc32(bytes) {
  let sum = -1
  for (const b of bytes) {
    sum ^= b
    for (let k=0;k<8;k++) sum = (sum>>>1) ^ ((sum&1) ? 0xedb88320 : 0)
  }
  return (sum^-1)>>>0
}
export function cleanName(s, fallback = 'Собеседник') {
  return String(s ?? '').normalize('NFC').replace(/[\u0000-\u001f\u007f-\u009f\u202a-\u202e\u2066-\u2069]/g, '')
    .trim().replace(/\s+/g,' ').slice(0,40).replace(/[\uD800-\uDBFF]$/,'') || fallback
}
export function fitName(s, length) {
  let v=''
  for (const c of cleanName(s)) {
    if (utf(v+c).length>length) break
    v+=c
  }
  return utf(v)
}
export const safeFile = s => cleanName(s,'Файл').replace(/[\\/:?*"<>|]/g,'_').replace(/^\.+/,'_')

// One-to-one mapping for the subset that round-trips. No substitution of
// unsupported characters, transliteration or normalization of message text.
const cp1251 = new TextDecoder('windows-1251', { fatal:true })
const reverse = new Map()
for (let i=0;i<256;i++) {
  try {
    const c=cp1251.decode(Uint8Array.of(i))
    if (c!=='�') reverse.set(c,i)
  } catch { /* unassigned code */ }
}
export function packText(s) {
  const raw = utf(s)
  check(text(raw)===s,'В тексте есть неполный символ')
  if (raw.length>s.length) {
    const bytes=new Uint8Array(s.length)
    for (let i=0;i<s.length;i++) {
      const k=reverse.get(s[i])
      if (k===undefined) return { cp:false, data:raw }
      bytes[i]=k
    }
    if (cp1251.decode(bytes)===s) return { cp:true, data:bytes }
  }
  return { cp:false,data:raw }
}
export const unpackText = (b, cp) => cp ? cp1251.decode(b) : text(b)
