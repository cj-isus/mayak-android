import { Song } from '../vendor/undertone/song.mjs'
import { bin,b64,check,random } from './bytes.mjs'

const RATE=48000
export const musicSeconds = count => {
  const size=Song.lengths.find(n=>n>=count*48+1)
  check(count>0 && size,'Сократите послание до 22 пакетов')
  return Math.ceil(Song.seconds(size)+.15)
}
export function unpackSong(raw) {
  check(raw && Song.lengths.includes(raw.length) && raw[0]>=1 && raw[0]*48+1<=raw.length)
  return Array.from({length:raw[0]},(_,i)=>b64(raw.subarray(i*48+1,i*48+49)))
}
function packet(wires) {
  const n=Song.lengths.find(n=>n>=wires.length*48+1)
  check(n && wires.length>0)
  const data=random(n)
  data[0]=wires.length
  wires.forEach((v,i)=>{
    const wire=bin(v,48)
    check(wire.length===48)
    data.set(wire,i*48+1)
  })
  return data
}
function validate(channels) {
  check([1,2].includes(channels.length) && channels.every(c=>c.length===channels[0].length &&
    c.length<=RATE*150 && c.length>0 && c instanceof Float32Array),'Выберите до 2 мин 30 с звука в моно или стерео')
}
function wav(channels) {
  const frames=channels[0].length, ch=channels.length
  const size=frames*ch*2
  const buf=new ArrayBuffer(44+size), view=new DataView(buf)
  const mark=(at,s)=>[...s].forEach((v,i)=>view.setUint8(at+i,v.charCodeAt(0)))
  const n=(at,v)=>view.setUint32(at,v,true)
  const h=(at,v)=>view.setUint16(at,v,true)
  mark(0,'RIFF');n(4,size+36);mark(8,'WAVE');mark(12,'fmt ');n(16,16)
  h(20,1);h(22,ch);n(24,RATE);n(28,RATE*ch*2);h(32,ch*2);h(34,16)
  mark(36,'data');n(40,size)
  let peak=1
  for (const c of channels) for (let i=0;i<frames;i++) peak=Math.max(peak,Math.abs(c[i]))
  check(Number.isFinite(peak),'В записи есть повреждённые отсчёты')
  const gain=32767/peak
  for(let i=0;i<frames;i++) for(let c=0;c<ch;c++)
    view.setInt16(44+2*(i*ch+c),Math.round(channels[c][i]*gain),true)
  return new Uint8Array(buf)
}
export function wavMono(bytes) {
  const view=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength)
  const channels=view.getUint16(22,true)
  check([1,2].includes(channels) && view.getUint32(24,true)===48000)
  const mono=new Float32Array((bytes.length-44)/channels/2)
  for(let i=0;i<mono.length;i++) {
    for(let c=0;c<channels;c++) mono[i]+=view.getInt16(44+2*(i*channels+c),true)/(32768*channels)
  }
  return mono
}
export function reader(sync) {
  const r=new Song.Reader(sync)
  return samples=>{
    const packet=r.push(samples)
    return packet ? unpackSong(packet) : null
  }
}
export function readSong(channels,progress=()=>{}) {
  validate(channels)
  const data=Song.monoOf(channels)
  const push=reader(s=>progress('sync',s))
  for(let i=0;i<data.length;i+=65536) {
    const found=push(data.subarray(i,i+65536))
    if (found) return found
    progress('scan',i/data.length)
  }
  return push(new Float32Array(8192))
}
export function composeSong(channels,wires,progress=()=>{}) {
  validate(channels)
  const n=musicSeconds(wires.length)
  check(channels[0].length>=RATE*n,'Для этого послания выберите запись от '+n+' с')
  const packed=packet(wires)
  progress('mix',0)
  const info=Song.encode(channels,packed)
  const bytes=wav(channels)
  progress('verify',0)
  const got=readSong([wavMono(bytes)],(action,v)=>{ if(action==='scan') progress('verify',v) })
  check(got && got.length===wires.length && got.every((v,i)=>v===wires[i]),
    'Проверка WAV не прошла. Попробуйте более длинную запись с насыщенным звуком.')
  return {bytes,info}
}
