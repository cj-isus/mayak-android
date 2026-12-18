import { Chat } from './chat.mjs'
import { makeVault } from './vault.mjs'
import { Radio } from './radio.mjs'
import { Meter } from './spectrum.mjs'
import { act,button,h,icon,labelOf,note,summary } from './ui.mjs'
import { desktopWelcome,nav,pages,threadList,levelPanel,radioButton } from './pages.mjs'
import { conversation,draftEstimate,stateLabel,timeline } from './conversation.mjs'
import { action,decode,receiveCodes,send,verifyPeer } from './actions.mjs'

const $=q=>document.querySelector(q)
const keyFor=s=>JSON.stringify([s.settings.profile,s.settings.detail,s.settings.theme,s.settings.eco])
class App {
  bridge=window.MayakNative
  tab='chats'
  current=''
  query=''
  search=false
  reply=''
  drafts=new Map()
  meter=new Meter()
  async start() {
    this.chat=await Chat.create(await makeVault(this.bridge))
    this.radio=new Radio(this.chat,{bridge:this.bridge,
      update:()=>this.refresh(),signal:()=>this.signal(),notify:m=>this.notify(m),arrived:event=>this.arrived(event)})
    this.chat.onChange=()=>this.refresh()
    window.mayakBack=()=>this.back()
    this.system=matchMedia('(prefers-color-scheme:light)')
    this.system.addEventListener?.('change',()=>this.theme())
    this.desktop=matchMedia('(min-width: 860px)')
    this.desktop.addEventListener?.('change',()=>this.render())
    document.addEventListener('click',e=>this.click(e))
    const inspect=e=>{
      if(!e.target.matches('#panel canvas.scope') || !this.radio.enabled) return
      if(e.type==='pointerdown') e.target.setPointerCapture?.(e.pointerId)
      if(e.type==='pointermove' && !e.buttons) return
      this.meter.inspect(e.target,e.clientX,this.radio)
      this.ignoreGraphClick=Date.now()+500
    }
    document.addEventListener('pointerdown',inspect)
    document.addEventListener('pointermove',inspect)
    document.addEventListener('keydown',e=>this.key(e))
    document.addEventListener('visibilitychange',()=>{if(!document.hidden) this.viewed()})
    document.addEventListener('input',e=>{
      if(e.target.matches('#compose textarea')) this.measure()
      if(e.target.id==='query') {
        this.query=e.target.value
        $('#threads').innerHTML=threadList(this.chat.state,this.query,this.current)
      }
    })
    document.addEventListener('submit',e=>{
      e.preventDefault()
      if(e.target.id==='compose') this.run(()=>send(this,'sound'))
      if(e.target.id==='sheet-form') this.run(()=>action(this,e.target.dataset.submit))
    })
    $('#sheet').addEventListener('cancel',e=>{ e.preventDefault();this.dismiss() })
    $('#sheet').addEventListener('click',e=>{
      if(e.target===$('#sheet') && e.clientY<e.target.getBoundingClientRect().top) this.dismiss()
    })
    window.addEventListener('pagehide',()=>{
      if(!this.bridge) this.radio.off()
      this.dismiss()
    })
    setInterval(()=>this.signal(),480)
    this.render()
    if (!this.bridge && location.hash.startsWith('#M2.K.')) {
      const code=location.hash.slice(1)
      history.replaceState(null,'',location.pathname+location.search)
      this.run(()=>this.decode(code))
    }
  }
  theme() {
    const t=this.chat.state.settings.theme
    const light=t==='light'||(t==='auto'&&this.system.matches)
    document.documentElement.dataset.light=String(light)
    $('meta[name=theme-color]').content=light?'#f3f5f3':'#11191d'
    this.bridge?.light(light)
  }
  notify(message) {
    const toast=$('#sheet').open?$('#sheet-toast'):$('#toast')
    if(!toast) return
    toast.textContent=String(message||'Что-то пошло не так')
    toast.hidden=false
    clearTimeout(toast.timer)
    toast.timer=setTimeout(()=>{toast.hidden=true},4200)
  }
  async run(fn) {
    try {return await fn()}
    catch(e) {this.notify(e?.message||'Не удалось выполнить действие')}
  }
  click(e) {
    const button=e.target.closest('button[data-action]')
    if(!button || button.disabled || (button.matches('.monitor') && this.ignoreGraphClick>Date.now())) return
    if(this.afterSwipe && Date.now()-this.afterSwipe<400) return
    const {action:name,id}=button.dataset
    this.run(()=>action(this,name,id))
  }
  key(e) {
    if(e.key==='Escape' && !$('#sheet').open) {e.preventDefault();this.back()}
    if(e.target.matches('#compose textarea') && e.key==='Enter' && !e.shiftKey && !e.isComposing &&
      (e.ctrlKey || e.metaKey || matchMedia('(pointer:fine)').matches)) {
      e.preventDefault()
      this.run(()=>send(this,'sound'))
    }
  }
  back() {
    if($('#sheet').open) {this.dismiss();return true}
    if(this.reply) {this.answer('');return true}
    if(this.tab==='air' && this.returnChat) {
      this.navigate('chats',this.returnChat)
      this.returnChat=''
      return true
    }
    if(this.current) {this.navigate('chats');return true}
    if(this.tab!=='chats' || this.search) {this.navigate('chats');return true}
    return false
  }
  navigate(tab,id='') {
    this.dismiss()
    this.keepDraft()
    this.tab=tab
    this.search=false
    this.query=''
    this.reply=''
    this.current=id
    this.render()
    if(id) this.viewed()
  }
  sheet(title,content,onClose) {
    const el=$('#sheet')
    this.cleanup?.()
    this.cleanup=onClose
    el.innerHTML=`<div class="sheet-inner"><header><h2 id="sheet-title">${h(title)}</h2>${act('dismiss','close','Закрыть')}</header>
      <div id="sheet-body">${content}</div><div class="toast" id="sheet-toast" role="status" hidden></div></div>`
    if(!el.open) el.showModal()
    el.scrollTop=0
    const first=el.querySelector('input[type="text"],textarea')
    if(first) first.focus({preventScroll:true})
  }
  dismiss() {
    if(!$('#sheet').open) return
    this.cleanup?.()
    this.cleanup=null
    this.pending=null
    $('#sheet').close()
    $('#sheet').replaceChildren()
    this.viewed()
  }
  keepDraft() {
    const textarea=$('#compose textarea')
    if(textarea && this.current) this.drafts.set(this.current,textarea.value)
  }
  render() {
    this.theme()
    this.lastSettings=keyFor(this.chat.state)
    $('#app').dataset.chat=String(!!this.current)
    $('#nav').innerHTML=nav(this.tab)
    $('#panel').innerHTML=pages[this.tab](this)
    $('#detail').innerHTML=this.current?conversation(this):desktopWelcome()
    if(this.current) {
      const box=$('#compose textarea')
      box.value=this.drafts.get(this.current)||''
      this.measure()
      this.answer(this.reply,false)
      const list=$('#history')
      list.scrollTop=list.scrollHeight
      this.lastHistory=list.innerHTML
      list.addEventListener('scroll',()=>this.viewed(),{passive:true})
      this.swipe(list)
    }
    this.signal()
    this.viewed()
  }
  refresh() {
    if(this.queued) return
    this.queued=requestAnimationFrame(()=>{
      this.queued=0
      if(!this.chat || !this.radio) return
      const s=this.chat.state
      if(keyFor(s)!==this.lastSettings) this.theme()
      this.lastSettings=keyFor(s)
      const input=$('#query')
      if(input) $('#threads').innerHTML=threadList(s,this.query,this.current)
      else {
        const pos=$('#panel .scroll')?.scrollTop||0
        $('#panel').innerHTML=pages[this.tab](this)
        $('#panel .scroll').scrollTop=pos
      }
      if(this.current) {
        const list=$('#history')
        if(!list) {this.render();return}
        const atEnd=list.scrollHeight-list.scrollTop-list.clientHeight<82
        const pos=list.scrollTop,html=timeline(this)
        if(this.lastHistory!==html) {
          list.innerHTML=html
          this.lastHistory=html
          list.scrollTop=atEnd?list.scrollHeight:pos
        }
        $('#monitor-wrap').innerHTML=s.settings.detail?levelPanel(this,true):''
        $('.dialog-head [data-action="radio"]').outerHTML=radioButton(this.radio)
        if(this.reply && !s.messages.some(m=>m.id===this.reply)) this.answer('',false)
        this.measure()
      }
      this.signal()
      this.viewed()
    })
  }
  viewed() {
    if(!this.current || this.viewQueued) return
    this.viewQueued=requestAnimationFrame(()=>{
      this.viewQueued=0
      const list=$('#history')
      if(!list || !this.current || !this.radio.visible || document.hidden || $('#sheet').open) return
      const rect=list.getBoundingClientRect()
      const s=this.chat.state
      const ids=[...list.querySelectorAll('.theirs')].filter(el=>{
        const r=el.getBoundingClientRect()
        return r.height && Math.min(r.bottom,rect.bottom)-Math.max(r.top,rect.top)>=Math.min(32,r.height*.65)
      }).map(el=>el.dataset.message).filter(id=>s.messages.some(m=>m.id===id&&!m.viewed))
      if(ids.length) this.run(()=>this.chat.markRead(this.current,ids))
    })
  }
  signal() {
    if(document.hidden) return
    this.meter.update(this.radio)
    const s=this.chat.state
    const now=Date.now(),job=this.radio.tx
    if(this.current) {
      const id=job?.id
      const current=id && s.messages.find(m=>m.id===id)
      const bar=id && document.querySelector('[data-bar="'+id+'"]')
      if(bar && current) {
        bar.classList.add('running')
        bar.firstElementChild.style.transform='scaleX('+this.radio.progress+')'
        const status=document.querySelector('[data-status="'+id+'"]')
        if(status) status.textContent=stateLabel(this,current,now)
      }
      const pending=s.messages.filter(m=>m.chat===this.current && m.routes?.some(r=>r.stage==='paused'))
      if (pending.length && !job) {
        const item=pending.at(-1),status=document.querySelector('[data-status="'+item.id+'"]')
        if(status) status.textContent=stateLabel(this,item,now)
      }
    }
    const timer=$('#discovery-timer'), relay=$('#relay-timer')
    if(timer) timer.textContent=s.settings.discoverUntil>now?'Осталось '+Math.ceil((s.settings.discoverUntil-now)/1000)+' с':''
    if(relay) relay.textContent=s.settings.relayUntil>now?'Осталось '+Math.ceil((s.settings.relayUntil-now)/60000)+' мин':'Остановлено'
  }
  measure() {
    const box=$('#compose textarea')
    if(!box) return
    this.keepDraft()
    box.style.height='auto'
    box.style.height=Math.min(122,Math.max(box.scrollHeight,24))+'px'
    const estimate=draftEstimate(this,box.value)
    $('#estimate').textContent=estimate.label
    $('#estimate').classList.toggle('bad',!!estimate.label&&estimate.disabled)
    $('#compose .send').disabled=estimate.disabled
  }
  answer(id,focus=true) {
    this.reply=id||''
    const m=this.chat.state.messages.find(m=>m.id===id && m.chat===this.current)
    const display=m?.from===this.chat.state.me.id?'Вы':labelOf(this.chat.state,m?.from)
    const strip=$('#reply-strip')
    if(!strip) return
    strip.innerHTML=m?`${icon('reply',19)}<span class="row-main"><strong>${h(display)}</strong><small>${h(summary(m))}</small></span>${act('unreply','close','Отменить ответ')}`:''
    this.measure()
    if(focus) $('#compose textarea')?.focus()
  }
  swipe(list) {
    let drag
    list.addEventListener('pointerdown',e=>{
      const el=e.target.closest('.message')
      if(el && e.pointerType==='touch') drag={el,start:e.clientX,y:e.clientY}
    })
    list.addEventListener('pointermove',e=>{
      if(!drag) return
      const dx=e.clientX-drag.start
      if(Math.abs(e.clientY-drag.y)>24) {reset();return}
      if(dx>0) drag.el.style.transform='translateX('+Math.min(65,dx*.7)+'px)'
    })
    const reset=()=>{
      if(drag) drag.el.style.transform=''
      drag=null
    }
    list.addEventListener('pointercancel',reset)
    list.addEventListener('pointerup',e=>{
      if(drag && e.clientX-drag.start>66) {
        this.afterSwipe=Date.now()
        this.answer(drag.el.dataset.message)
      }
      reset()
    })
  }
  arrived(event) {
    if(event.status==='message' && event.chat!==this.current)
      this.notify('Новое сообщение · '+labelOf(this.chat.state,event.chat))
    if(event.status==='nearby') this.notify('Рядом · '+event.peer.label)
  }
  decode(code) {return decode(this,code)}
  receiveCodes(wires,source) {return receiveCodes(this,wires,source)}
  verifyPeer(p) {return verifyPeer(this,p)}
}
const app=new App()
app.start().catch(e=>{
  $('#panel').innerHTML=`<div class="scroll padded"><h2>Не удалось открыть «Маяк»</h2>
    ${note(e?.message||'Проверьте доступ к локальному хранилищу.')}
    ${button('reload','Повторить','retry')}</div>`
  $('[data-action="reload"]').onclick=()=>location.reload()
})
