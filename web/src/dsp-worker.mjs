import { makeModem } from './dsp.mjs'
import { bin,b64 } from './bytes.mjs'

let rx
self.onmessage=async({data})=>{
  try {
    if(data.op==='init') {
      rx=await makeModem(data.wasm,data.mask)
      self.postMessage({type:'ready'})
    } else if(data.op==='mic') {
      const blocks=rx.feed(data.samples)
      for (const f of blocks) self.postMessage({type:'frame',...f,wire:b64(f.wire)})
      self.postMessage({type:'activity',value:rx.activity()})
    } else if(data.op==='reset') rx.reset(data.mask)
    else if(data.op==='sound') {
      const pcm=rx.encode(bin(data.wire,48),data.mode)
      self.postMessage({type:'pcm',token:data.token,pcm},[pcm.buffer])
    }
  } catch {
    self.postMessage({type:'inputError',message:'Ошибка звукового модуля'})
  }
}
