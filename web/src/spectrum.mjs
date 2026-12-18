import { profiles,timeLabel } from './profiles.mjs'
import { h } from './ui.mjs'

const q=(v,lo,hi)=>Math.max(lo,Math.min(hi,v))
const freq=v=>(v/1000).toFixed(2).replace('.',',')+' кГц'
const reduced=matchMedia('(prefers-reduced-motion: reduce)')
const lite=()=>document.documentElement.dataset.light==='true'
function surface(canvas) {
  const scale=Math.min(window.devicePixelRatio||1,2.5)
  const w=Math.round(canvas.clientWidth),height=Math.round(canvas.clientHeight)
  if (w<10 || height<10) return null
  const W=Math.round(w*scale),H=Math.round(height*scale)
  if(canvas.width!==W||canvas.height!==H) {canvas.width=W;canvas.height=H}
  const g=canvas.getContext('2d')
  g.setTransform(scale,0,0,scale,0,0)
  g.clearRect(0,0,w,height)
  return [g,w,height]
}
function levels(r,mode,scale) {
  const [from,end]=scale==='all'?[0,512]:scale==='detail'?[427,491]:mode===4?[64,192]:[384,512]
  const values=r.spectrum.subarray(from,end)
  let peak=0,sum=0
  for(let i=0;i<values.length;i++) {
    if (values[i]<values[peak]) peak=i
    sum+=values[i]
  }
  const max=-values[peak],snr=Math.round(sum/values.length+max)
  return {values,peak,max,snr,from,end,valid:r.enabled&&max>-105&&snr>=7,
    frequency:(from+peak)*46.875}
}
function plot(canvas,r,status,signal,mode,waves,selectedBin) {
  const view=surface(canvas)
  if (!view) return
  const [g,w,H]=view, mini=canvas.closest('.mini')!==null
  const {values,peak,valid,from,end,frequency}=signal
  const base=H-(mini?4:24), top=mini?3:12, pad=mini?2:12
  const accent=lite()?'#6551aa':'#d1c1ff', mint=lite()?'#147960':'#93eed0'
  const color=status.tx?accent:mint
  g.lineWidth=1
  g.strokeStyle=lite()?'#223c4626':'#b9d1d528'
  const cols=mini?6:6
  const val=(bin)=>pad+(w-2*pad)*(bin-from)/(end-from)
  for(let i=0;i<=cols;i++) {
    const x=pad+(w-2*pad)*i/cols
    g.setLineDash([2,4])
    g.beginPath();g.moveTo(x,top);g.lineTo(x,base);g.stroke()
    if(!mini) {
      g.font='11px system-ui, sans-serif'
      g.fillStyle=lite()?'#586b6c':'#a0b7bc'
      g.textAlign='center'
      const label=Math.round((from+(end-from)*i/cols)*46.875/100)/10
      g.fillText(String(label).replace('.',','),x,H-5)
    }
  }
  g.setLineDash([])
  for(let i=0;i<=(mini?1:3);i++) {
    const y=top+(base-top)*i/(mini?1:3)
    g.lineWidth=.6
    g.beginPath();g.moveTo(pad,y);g.lineTo(w-pad,y);g.stroke()
  }
  const x0=val(profiles[mode].hz/46.875)
  const bw=(mode===0?1350:mode===4?3000:750)/(46.875*(end-from))*(w-2*pad)
  g.fillStyle=lite()?'#7b54de14':'#bea2ff13'
  g.fillRect(x0-bw/2,top,bw,base-top)
  if (status.tx) {
    // This is a progress trace, never a microphone measurement.
    const u=q(r.progress,0,1),x=pad+(w-2*pad)*u
    g.fillStyle=accent
    g.lineCap='round'
    for(let i=pad;i<w-pad;i+=4) {
      const d=(i-x)/w
      const height=(base-top)*.9*(.13+.85*Math.exp(-d*d*40))*(.45+.50*Math.cos(.22*i)**2)
      g.strokeStyle=i>x?(lite()?'#b8b2c8':'#605b77'):accent
      g.lineWidth=2.1
      g.beginPath();g.moveTo(i,(base+top-height)/2);g.lineTo(i,(base+top+height)/2);g.stroke()
    }
    return
  }
  g.beginPath()
  g.moveTo(pad,base)
  for(let i=0;i<values.length;i++) {
    const raw=r.enabled ? q((104-values[i])/88,0,1) : 0
    const a=waves[i]===undefined||reduced.matches?raw:Math.max(raw,waves[i]*.80)
    waves[i]=a
    const x=val(from+i),y=base-a*(base-top)
    g.lineTo(x,y)
  }
  g.lineTo(w-pad,base)
  g.lineWidth=mini?1.55:1.75
  g.strokeStyle=r.enabled?color:(lite()?'#9aa8ab':'#586970')
  g.lineJoin='round'
  g.stroke()
  const grad=g.createLinearGradient(0,top,0,base)
  grad.addColorStop(0,lite()?'#00917560':'#8efad960')
  grad.addColorStop(1,'#44ccb900')
  g.fillStyle=grad;g.fill()
  const pinned=selectedBin!=null && selectedBin>=from && selectedBin<end
  if(valid || pinned) {
    const bin=pinned?selectedBin:from+peak
    const x=val(bin),y=base-waves[bin-from]*(base-top)
    if(pinned) {
      g.strokeStyle=accent
      g.lineWidth=1.2
      g.beginPath();g.moveTo(x,top);g.lineTo(x,base);g.stroke()
    }
    g.fillStyle=color
    g.beginPath();g.arc(x,y,3,0,2*Math.PI);g.fill()
    if(!mini) {
      g.font='bold 11px system-ui'
      g.textAlign='center'
      const value=pinned?Math.round(bin*46.875)+' Гц · −'+values[bin-from]+' дБFS':freq(frequency)
      const half=g.measureText(value).width/2+3
      g.fillText(value,q(x,half,w-half),Math.max(11,y-8))
    }
  }
}
function waterfall(canvas,rows,empty) {
  const view=surface(canvas)
  if(!view) return
  const [g,w,height]=view
  const light=lite()
  g.fillStyle=light?'#deedeb':'#13272e'
  g.fillRect(0,0,w,height)
  if(empty || !rows.length) {
    g.textAlign='center'
    g.fillStyle=light?'#38595b':'#9ab4bb'
    g.font='13px system-ui'
    g.fillText('Включите микрофон для измерений',w/2,height/2+5)
    return
  }
  rows.forEach((v,j)=>{
    for(let i=0;i<v.length;i++) {
      const a=q((103-v[i])/65,0,1)
      if (a<.05) continue
      g.fillStyle=light?`rgba(50,74,134,${a})`:`rgba(${a>.72?'206,183,255':'104,239,207'},${a})`
      g.fillRect(w*i/v.length,j*3,Math.ceil(w/v.length),3)
    }
  })
}
export class Meter {
  scale='high'
  cursor=null
  until=0
  setScale(key) {
    this.scale=key
    this.waves=[]
    this.rows=[]
    this.cursor=null
  }
  inspect(canvas,x,radio) {
    if(!radio.enabled || radio.tx || canvas.closest('.mini')) return
    const box=canvas.getBoundingClientRect()
    const sf=levels(radio,radio.status().mode??Number(canvas.dataset.mode),this.scale)
    const p=q((x-box.left-12)/(box.width-24),0,1)
    this.cursor=sf.from+Math.round(p*(sf.end-sf.from-1))
    this.until=Date.now()+3200
    this.update(radio)
  }
  waves=[]
  rows=[]
  lastUpdate=0
  update(r) {
    const status=r.status()
    const canvases=document.querySelectorAll('canvas.scope')
    const primary=canvases[0]
    if(!primary) return
    const selected=status.mode??Number(primary.dataset.mode)
    const mini=!!primary.closest('.mini')
    const sf=levels(r,selected,mini?'high':this.scale)
    const range=sf.from+'-'+sf.end
    if(this.lastRange!==range) {
      this.lastRange=range
      this.waves=[]
      this.rows=[]
      this.cursor=null
    }
    if (!r.enabled) {this.rows=[];this.waves=[]}
    else if (!r.tx && r.refreshTime!==this.lastUpdate) {
      if((this.lastMode===4)!==(selected===4)) this.rows=[]
      this.rows.unshift(sf.values.slice())
      this.rows.length=Math.min(40,this.rows.length)
      this.lastUpdate=r.refreshTime;this.lastMode=selected
    }
    for(const canvas of canvases) {
      const box=canvas.parentElement
      const mode=status.mode??Number(canvas.dataset.mode)
      plot(canvas,r,status,sf,mode,this.waves,Date.now()<=this.until?this.cursor:null)
      box.querySelector('[data-state]').textContent=status.title+(status.progress!==undefined?' · '+Math.round(status.progress*100)+'%':'')
      box.querySelector('[data-band]').textContent=profiles[mode].band
      box.querySelector('[data-level]').textContent=r.tx?timeLabel((1-r.progress)*r.tx.duration)+(r.tx.level?' · '+r.tx.level+' %':''):
        sf.valid?freq(sf.frequency)+' · '+sf.max+' дБFS':r.enabled?'Нет явного пика':'Включить'
    }
    const fall=document.querySelector('.waterfall')
    if(fall) waterfall(fall,this.rows,!r.enabled)
    const el=document.querySelector('#meter-detail')
    const recent=document.querySelector('#meter-recent')
    if(recent) {
      const event=r.lastFrame
      const rejected=r.lastRejected
      const bad=rejected && (!event || event.at<rejected.at)
      const info=bad?rejected:event
      const show=!!info && Date.now()-info.at<120000
      recent.hidden=!show
      if(show) {
        const name=bad?'Кадр не прошёл проверку':({message:'Сообщение принято',control:'Ответ проверен',partial:'Принята часть',nearby:'Карточка рядом',held:'Ответ посредника',stored:'Принято на хранение'})[event.status]
        const when=new Date(info.at).toLocaleTimeString('ru-RU')
        recent.textContent=when+' · '+name+' · '+profiles[info.mode].band
      }
    }
    const rate=document.querySelector('#meter-rate')
    if (rate) rate.textContent=r.rate?freq(r.rate):'Частота в кГц'
    if (el) {
      const last=r.lastFrame
      const fields=[['Пик',!r.tx&&sf.valid?freq(sf.frequency):'—'],
        ['Над фоном',!r.tx&&sf.valid?sf.snr+' дБ':'—'],
        ['Громкость',r.max?r.volume+' / '+r.max:'Системная'],
        ['Совпало бит',last?.quality?last.quality+' %':'—'],
        ['Сдвиг',last?.offset!=null?last.offset.toFixed(1).replace('.',',')+' Гц':'—'],
        ['Повторы',last?last.combined?'Сложены':'Один кадр':'—']]
      const html=fields.map(([title,value])=>`<span><small>${h(title)}</small><b>${h(value)}</b></span>`).join('')
      if(el.innerHTML!==html) el.innerHTML=html
    }
  }
}
