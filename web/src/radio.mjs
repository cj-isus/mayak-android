import { BrowserRadio } from './browser-radio.mjs'
import { bin } from './bytes.mjs'
import { PING,PONG } from './framing.mjs'
import { profiles,playTime,compactMs } from './profiles.mjs'
import { compact } from './security.mjs'
import { plan } from './delivery.mjs'

const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms))
export class Radio {
  constructor(chat,{bridge,update,signal,notify,arrived}) {
    Object.assign(this,{chat,bridge,update,signal,notify,arrived})
    this.device=bridge||new BrowserRadio(e=>this.event(e))
    this.enabled=false
    this.turnAfter=0
    this.timerEnd=0
    this.held=false
    this.visible=!document.hidden
    this.activity=0
    this.progress=0
    this.spectrum=new Uint8Array(512).fill(120)
    this.refreshTime=0
    this.tickAt=0
    this.nativeListener=e=>this.event(e)
    window.mayakEvent=this.nativeListener
    this.visibility=()=>{
      this.visible=!document.hidden
      if (!this.visible && !this.bridge && (this.enabled||this.starting)) this.off()
      this.update()
    }
    document.addEventListener('visibilitychange',this.visibility)
    this.interval=setInterval(()=>this.pump().catch(e=>this.fault(e.message)),50)
    bridge?.ready()
  }
  dispose() {
    clearInterval(this.interval)
    document.removeEventListener('visibilitychange',this.visibility)
    if(!this.bridge) this.off()
    if(window.mayakEvent===this.nativeListener) delete window.mayakEvent
  }
  listen() {
    if(this.starting) return
    this.held=false
    this.starting=!this.enabled
    const {profile,eco}=this.chat.state.settings
    this.device.listen(profile==='audible',eco)
    this.update()
  }
  off() {
    this.held=true
    this.starting=false
    this.enabled=false
    this.timerEnd=0
    this.activity=0
    this.device.off()
    this.update()
  }
  async background(minutes) {
    if(!this.bridge) return
    if(minutes && !this.enabled) {
      this.listen()
      for(let i=0;i<200 && this.starting;i++) await delay(80)
      if(!this.enabled) return
    }
    this.bridge.background(minutes)
  }
  pauseJob(id) {
    if (this.tx && (!id || this.tx.id===id)) this.device.cancel()
  }
  prioritize() {
    if (!this.enabled || this.held) this.listen()
    if (this.tx && (!this.tx.fresh || this.tx.total>1)) this.device.cancel()
    this.turnAfter=Math.min(this.turnAfter,Date.now()+80)
  }
  resetTx() {this.tx=null;this.progress=0;this.activity=0}
  fault(message) {
    this.held=true
    this.starting=false
    this.resetTx()
    this.notify(message||'Приём прерван')
    this.update()
  }
  async pump() {
    const now=Date.now()
    if (this.pumping) return
    this.pumping=true
    try {
      if (now-this.tickAt>=950) {
        this.tickAt=now
        await this.chat.tick()
        if (this.timerEnd && now>this.timerEnd) this.off()
      }
      if (!this.enabled || this.held || (!this.visible && now>=this.timerEnd)) return
      if (this.tx) {
        if (now>this.tx.deadline) {
          this.device.cancel()
          this.fault('Динамик не ответил. Нажмите «Возобновить».')
        }
        return
      }
      if(now<this.turnAfter || (this.activity>0 && now-this.refreshTime<440)) return
      const pending=plan(this.chat.state,now)
      if (!pending) return
      if (!this.visible && pending.kind==='discover') return
      const job=await this.chat.next()
      if(!job || !this.enabled || this.held) return
      this.tx=job
      job.duration=job.wires.length===1 && compact(bin(job.wires[0]))?compactMs[job.mode]:playTime(job.wires.length,job.mode)
      job.deadline=now+job.duration+4000
      this.progress=0
      this.update()
      this.device.play(job.token,job.mode,job.wires.join(','),this.chat.state.settings.peak)
    } finally { this.pumping=false }
  }
  async event(e) {
    try {
      const now=Date.now()
      switch(e.type) {
        case 'visibility':
          this.visible=e.visible
          break
        case 'timer':
          this.timerEnd=e.remaining ? now+e.remaining : 0
          break
        case 'listening':
          this.enabled=e.value
          if(e.value) {this.held=false; this.faultMessage=null}
          if(e.remaining!==undefined) this.timerEnd=e.remaining?now+e.remaining:0
          this.starting=false
          if (!e.value) {this.activity=0;this.spectrum.fill(120);this.resetTx()}
          if (e.volume!==undefined) this.volume=e.volume
          if (e.max!==undefined) this.max=e.max
          if (e.rate) this.rate=e.rate
          break
        case 'spectrum':
          this.spectrum=bin(e.levels,512)
          this.activity=e.activity
          if (e.volume!==undefined) this.volume=e.volume
          this.refreshTime=now
          this.signal()
          return
        case 'progress':
          if(this.tx?.token===e.token) {
            this.progress=Math.min(1,e.sent/e.total)
            if(e.level) this.tx.level=e.level
            this.tx.playingAt ||= now
            this.signal()
          }
          return
        case 'frame': {
          this.turnAfter=now+170
          const info=await this.chat.receive(bin(e.wire,48),{source:'sound',mode:e.mode,
            quality:e.quality,offset:e.offset,combined:e.combined})
          if (e.ticket) this.bridge?.done(e.ticket)
          if (info.status==='unverified') {
            this.lastRejected={at:now,quality:e.quality,mode:e.mode}
            return
          }
          if (['message','partial','control','nearby','stored','held'].includes(info.status)) {
            this.lastFrame={...info,at:now,quality:e.quality,mode:e.mode,offset:e.offset,combined:e.combined}
            this.arrived(info)
          }
          break
        }
        case 'sent':
        case 'cancelled':
        case 'txError': {
          const job=this.tx
          if(job?.token!==e.token) return
          this.turnAfter=now+70
          if(e.type==='txError') {this.fault(e.message);return}
          if(e.type==='sent') await this.chat.sent(job)
          this.resetTx()
          break
        }
        case 'inputError': this.enabled=false;this.fault(e.message);return
        case 'timeLimit': this.notify('Время фонового приёма закончилось');break
        case 'warning': this.notify(e.message); break
        case 'saved':this.notify('Файл сохранён');break
        default:return
      }
      this.update()
    } catch (error) {
      this.fault(error.message)
    }
  }
  status(now=Date.now()) {
    if (this.tx) {
      const tx=this.tx
      const title=tx.kind==='control' ? (tx.type===PING || tx.type===PONG ? 'Проверяем связь' : 'Подтверждаем приём') :
        tx.kind==='discover' ? 'Показываем ваш профиль' : tx.kind==='relay' ? 'Передаём дальше' :
        tx.attempt>1 ? 'Досылаем часть '+(tx.index+1) : tx.total>1 ? 'Передаём '+(tx.index+1)+' из '+tx.total : 'Передаём'
      return {title,mode:tx.mode,progress:this.progress,tx:true}
    }
    if(this.starting) return {title:'Включаем микрофон'}
    if(!this.enabled) return {title:'Микрофон выключен'}
    if(this.held) return {title:'Очередь на паузе'}
    if (this.activity && now-this.refreshTime<440) {
      const mode=Math.floor(this.activity/1000)-1
      if(profiles[mode]) return {title:'Принимаем',mode,progress:this.activity%1000/1000,rx:true}
    }
    if(this.volume===0) return {title:'Звук выключен · только приём'}
    if(this.timerEnd>now) return {title:'В фоне ещё '+Math.ceil((this.timerEnd-now)/60000)+' мин'}
    return {title:'Слушаем эфир'}
  }
}
