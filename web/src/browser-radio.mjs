import { b64,bin,check } from './bytes.mjs'

export function workerFrom(source) {
  const script=URL.createObjectURL(new Blob([source],{type:'text/javascript'}))
  try { return new Worker(script) }
  finally { URL.revokeObjectURL(script) }
}

export function audioContext() {
  const Context=window.AudioContext||window.webkitAudioContext
  check(Context,'На этом устройстве нет Web Audio. Используйте QR.')
  return new Context({sampleRate:48000,latencyHint:'interactive'})
}

export async function captureNode(ctx,receive) {
  if(ctx.audioWorklet && window.AudioWorkletNode) {
    const local=location.protocol==='file:'
    const url=local ? 'data:application/javascript;base64,'+btoa(MAYAK_WORKLET) :
      URL.createObjectURL(new Blob([MAYAK_WORKLET],{type:'text/javascript'}))
    try {
      await ctx.audioWorklet.addModule(url,{credentials:'omit'})
      const capture=new AudioWorkletNode(ctx,'mayak-capture')
      capture.port.onmessage=e=>receive(e.data)
      return capture
    } catch (error) {
      // Some local-file origins expose the API but reject worklet modules.
      if (!ctx.createScriptProcessor || ctx.state==='closed') throw error
    } finally { if(!local) URL.revokeObjectURL(url) }
  }
  const capture=ctx.createScriptProcessor(1024,1,1)
  capture.onaudioprocess=e=>receive(Int16Array.from(e.inputBuffer.getChannelData(0),
    x=>Math.max(-32768,Math.min(32767,Math.round(x*32768)))))
  return capture
}

export class BrowserRadio {
  constructor(emit) { this.emit=emit }
  async listen(audible,eco) {
    const mask=audible?31:15
    this.mask=mask
    this.eco=eco
    if (this.session) {
      this.session.worker?.postMessage({op:'reset',mask})
      return
    }
    const s={meter:0,activity:0,muteUntil:0,playing:null,received:0}
    this.session=s
    try {
      check(navigator.mediaDevices?.getUserMedia,'Микрофон недоступен. Откройте страницу по HTTPS или используйте QR.')
      const ctx=s.ctx=audioContext()
      await ctx.resume()
      check(ctx.sampleRate===48000,'Нужна частота 48 кГц. На этом устройстве доступен QR.')
      s.stream=await navigator.mediaDevices.getUserMedia({ audio:{channelCount:1,sampleRate:48000,
        echoCancellation:false,autoGainControl:false,noiseSuppression:false} })
      if(this.session!==s) {s.stream.getTracks().forEach(t=>t.stop());return}
      const track=s.stream.getAudioTracks()[0]
      track.onended=()=>this.fault('Браузер выключил микрофон')
      const worker=s.worker=workerFrom(MAYAK_DSP_WORKER)
      await new Promise((resolve,reject)=>{
        const timeout=setTimeout(()=>reject(new Error('Модем не запустился')),8000)
        worker.onerror=()=>{clearTimeout(timeout);reject(new Error('Не удалось открыть модем'))}
        worker.onmessage=({data})=>{
          if (data.type==='ready') {clearTimeout(timeout);resolve()}
          if (data.type==='inputError') {clearTimeout(timeout);reject(new Error(data.message))}
        }
        const wasm=bin(MAYAK_WASM)
        worker.postMessage({op:'init',mask,wasm},[wasm.buffer])
      })
      if(this.session!==s) return
      worker.onerror=()=>this.fault('Звуковой модуль недоступен')
      worker.onmessage=({data})=>{
        if(this.session!==s) return
        if(data.type==='activity') s.activity=data.value
        else if(data.type==='pcm') {
          if(s.playing?.token===data.token) this.render(s,data.pcm)
        } else this.emit(data)
      }
      const src=ctx.createMediaStreamSource(s.stream), meter=ctx.createAnalyser()
      meter.fftSize=1024
      meter.smoothingTimeConstant=.28
      src.connect(meter)
      const sink=ctx.createGain()
      sink.gain.value=0
      sink.connect(ctx.destination)
      const receive=samples=>{
        if(this.session!==s || s.playing || performance.now()<s.muteUntil) return
        worker.postMessage({op:'mic',samples},[samples.buffer])
        if (performance.now()-s.meter>(this.eco?230:65)) {
          const values=new Float32Array(512)
          meter.getFloatFrequencyData(values)
          const levels=Uint8Array.from(values,x=>Math.min(120,Math.max(0,Math.round(-x))))
          this.emit({type:'spectrum',levels:b64(levels),activity:s.activity})
          s.meter=performance.now()
        }
      }
      s.capture=await captureNode(ctx,receive)
      if(this.session!==s) {s.capture.port?.close();return}
      src.connect(s.capture)
      s.capture.connect(sink)
      ctx.onstatechange=()=>{
        if(this.session===s && ['closed','interrupted'].includes(ctx.state)) this.fault('Браузер прервал запись')
      }
      if(this.session===s) this.emit({type:'listening',value:true,rate:track.getSettings?.().sampleRate||ctx.sampleRate})
    } catch (error) {
      if(this.session===s) this.fault(error.name==='NotAllowedError'?'Разрешите микрофон в настройках браузера':error.message)
    }
  }
  fault(message) {this.off();this.emit({type:'inputError',message})}
  off() {
    const s=this.session
    this.session=null
    if (s) {
      if (s.playing) {
        clearInterval(s.playing.timer)
        this.emit({type:'cancelled',token:s.playing.token})
      }
      s.stream?.getTracks().forEach(t=>{ t.onended=null;t.stop() })
      s.worker?.terminate()
      s.capture?.port?.close()
      s.ctx?.close().catch(()=>{})
    }
    this.emit({type:'listening',value:false})
  }
  play(token,mode,raw,peak) {
    const s=this.session
    if(!s?.worker || s.playing || !(this.mask&(1<<mode)) || s.ctx.state!=='running') {
      this.emit({type:'txError',token,message:'Повторно включите приём в браузере'})
      return
    }
    const level=Math.min(peak||4,mode===4?2:18)
    s.playing={token,mode,level,queue:raw.split(','),all:[],cancel:false}
    this.next(s)
  }
  next(s) {
    const p=s.playing
    s.worker.postMessage({op:'sound',wire:p.queue.shift(),token:p.token,mode:p.mode})
  }
  render(s,pcm) {
    const p=s.playing
    p.all.push(pcm)
    if (p.queue.length) { this.next(s); return }
    const {ctx}=s
    const total=p.all.length*pcm.length+(p.all.length-1)*4320
    const buf=ctx.createBuffer(1,total,48000)
    p.all.forEach((v,i)=>buf.copyToChannel(Float32Array.from(v,x=>x/32768*(p.level/18)),0,i*(v.length+4320)))
    const source=p.source=ctx.createBufferSource(), gain=p.gain=ctx.createGain()
    source.buffer=buf
    source.connect(gain);gain.connect(ctx.destination)
    source.onended=()=>this.finish(s,p)
    p.start=ctx.currentTime
    source.start()
    p.timer=setInterval(()=>this.emit({type:'progress',token:p.token,level:p.level,total,
      sent:Math.min(total,Math.round((ctx.currentTime-p.start)*48000))}),65)
  }
  finish(s,p) {
    clearInterval(p.timer)
    if(this.session!==s || s.playing!==p) return
    s.playing=null
    s.muteUntil=performance.now()+42
    s.worker.postMessage({op:'reset',mask:this.mask})
    this.emit({type:p.cancel?'cancelled':'sent',token:p.token})
  }
  cancel() {
    const s=this.session,p=s?.playing
    if(!p) return
    p.cancel=true
    if(!p.source) {this.finish(s,p);return}
    const at=s.ctx.currentTime
    p.gain.gain.linearRampToValueAtTime(0,at+.008)
    p.source.stop(at+.009)
  }
}
