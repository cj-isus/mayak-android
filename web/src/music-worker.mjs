import { composeSong,readSong,reader } from './song.mjs'

let live
const progress=(phase,value)=>self.postMessage({type:'progress',phase,value})
self.onmessage=({data})=>{
  try {
    if(data.op==='encode') {
      const result=composeSong(data.channels,data.wires,progress)
      self.postMessage({type:'encoded',...result},[result.bytes.buffer])
    } else if(data.op==='file') {
      const wires=readSong(data.channels,progress)
      self.postMessage({type:'read',wires})
    } else if(data.op==='mic') {
      live ||= reader(s=>progress('sync',s))
      const wires=live(data.samples)
      if(wires) self.postMessage({type:'read',wires})
    }
  } catch(e) {self.postMessage({type:'error',message:e.message})}
}
