import { act,avatar,button,h,icon,labelOf,packetLabel,partLabel,summary } from './ui.mjs'
import { expectedTime,profiles,selectMode,timeLabel,timestamp } from './profiles.mjs'
import { prepare } from './framing.mjs'
import { delivered } from './delivery.mjs'
import { levelPanel,radioButton } from './pages.mjs'

const dateTag=t=>{
  const d=new Date(t),now=new Date()
  if(d.toDateString()===now.toDateString()) return 'Сегодня'
  now.setDate(now.getDate()-1)
  if(d.toDateString()===now.toDateString()) return 'Вчера'
  return d.toLocaleDateString('ru-RU',{day:'numeric',month:'long'})
}
export function routeLabel(r,now,enabled=true) {
  if (r.stage==='read') return 'Прочитано'
  if (r.stage==='delivered') return 'Доставлено'
  if (r.stage==='stopped') return 'Остановлено'
  if (r.stage==='ready') return r.method==='qr'?'Показать QR':'В аудиооткрытке'
  if (r.heldAt) return 'Сигнал от посредника · ждём адресата'
  if (r.stage==='paused' && now>=r.due) return 'Нет подтверждения'
  if (!enabled) return 'В очереди · включите приём'
  if (r.stage==='queued') return 'В очереди'
  if (r.stage==='waiting' && r.heard.some(Boolean)) return 'Принято частей · '+r.heard.filter(Boolean).length+'/'+r.heard.length
  if (r.stage==='waiting' && r.attempts.some(n=>n===0)) return 'Передано частей · '+r.attempts.filter(n=>n).length+'/'+r.attempts.length
  return 'Ждём подтверждения'
}
export function stateLabel(ui,m,now) {
  const sending=ui.radio.tx?.id===m.id
  if(sending) return ui.radio.status(now).title+' · '+Math.round(ui.radio.progress*100)+'%'
  const list=m.routes||[]
  if(list.length>1) {
    const n=list.filter(delivered).length
    return (list.every(r=>r.stage==='read')?'Прочитали ':'Доставлено ')+n+'/'+list.length
  }
  return list.length?routeLabel(list[0],now,ui.radio.enabled&&!ui.radio.held):'Получатель удалён'
}
export function bubble(ui,m) {
  const s=ui.chat.state
  const mine=m.from===s.me.id
  const done=mine && m.routes.length && m.routes.every(delivered)
  const replyTo=m.reply ? s.messages.find(x=>x.chat===m.chat && x.id===m.reply):null
  const heading=!mine && s.groups[m.chat]?`<b class="sender">${h(labelOf(s,m.from))}</b>`:''
  const quoted=m.reply?`<span class="quote">${h(replyTo?summary(replyTo):'Исходное сообщение удалено')}</span>`:''
  const content=m.file?`<span class="file-label">${icon('file')}${h(m.file.name)}</span>`:`<span class="body-text" dir="auto">${h(m.text)}</span>`
  const status=mine?`<span data-status="${h(m.id)}" class="delivery ${done?'good':''}">${h(stateLabel(ui,m,Date.now()))}</span>`:''
  const checks=done?icon('double',15):''
  return `<article class="message ${mine?'mine':'theirs'}" data-message="${h(m.id)}">
    <button class="bubble" type="button" data-action="message" data-id="${h(m.id)}">
    ${heading}${quoted}${content}
    <span class="msg-info">${status}<span class="when">${m.expires?icon('clock',13):''}${timestamp(m.at)}${checks}</span></span>
    <span class="progress-track" data-bar="${h(m.id)}"><span></span></span></button>
    ${mine && !done && m.routes.length===1 && m.routes[0].stage==='paused'?
      `<div class="fallback">${button('retry','Дослать','retry','ghost',m.id)}${button('show-qr','Показать QR','qr','ghost',m.id)}</div>`:''}
  </article>`
}
export function timeline(ui) {
  const s=ui.chat.state
  const messages=s.messages.filter(m=>m.chat===ui.current)
  if(!messages.length) return `<div class="quiet-start"><span>${icon('lock',24)}</span>
    <strong>Ключи проверены</strong><p>Оставьте чат открытым на двух устройствах и включите приём. Первое сообщение уйдёт через звук.</p>
    ${ui.radio.enabled?'':button('radio','Включить приём','mic','secondary')}</div>`
  let day='',html=''
  for(const m of messages) {
    const next=dateTag(m.at)
    if(day!==next) html+=`<span class="day">${h(next)}</span>`
    day=next
    html+=bubble(ui,m)
  }
  const transfer=s.partials.find(p=>p.peer===ui.current)
  if(transfer) html+=`<span class="day">Получено частей · ${Object.keys(transfer.parts).length} из ${transfer.total}</span>`
  return html
}
export function conversation(ui) {
  const s=ui.chat.state,item=s.groups[ui.current]||s.peers[ui.current]
  const subtitle=item.members?item.members.length+' участников · по отдельным ключам':'Контакт проверен'
  return `<div class="dialog-frame">
    <header class="dialog-head">${act('back','back','К чатам','back-chat')}
    <button type="button" class="buddy" data-action="contact">${avatar(item,'medium')}
      <span class="row-main"><strong>${h(item.label)}</strong><small>${icon('shield',13)}${h(subtitle)}</small></span></button>
    ${radioButton(ui.radio)}${act('contact','more','Действия с чатом')}</header>
    <div id="monitor-wrap">${s.settings.detail?levelPanel(ui,true):''}</div>
    <div id="history" class="history" aria-label="Переписка">${timeline(ui)}</div>
    <div class="composer-wrap"><div id="reply-strip"></div>
      <form class="composer" id="compose">
        ${act('attach','plus','Способ отправки и вложения','plus')}
        <div class="draft"><textarea rows="1" autocomplete="off" placeholder="Сообщение" aria-label="Сообщение" maxlength="6117"></textarea>
          <div class="estimate" id="estimate"></div></div>
        <button type="submit" class="send" aria-label="Отправить" disabled>${icon('send',24)}</button>
      </form></div></div>`
}
export function draftEstimate(ui,value) {
  const s=ui.chat.state, now=Date.now(), group=s.groups[ui.current]
  if (!value.trim()) return {label:'',disabled:true}
  try {
    const {count,data}=prepare({text:value,reply:ui.reply,expires:s.settings.ttl ? now+s.settings.ttl*1000 : 0,
      group,groupToken:group?'AAAAAAAAAAA':undefined})
    const recipients=(group?.members||[ui.current]).filter(id=>id!==s.me.id)
    if(recipients.some(id=>!s.peers[id]?.verified)) return {label:'Сначала проверьте всех участников',disabled:true}
    const ms=recipients.reduce((n,id)=>n+expectedTime(count,selectMode(s.peers[id],s.settings.profile,0,now),data.length<=8),0)
    const total=count*recipients.length
    return { label:(s.settings.profile==='audible'?'Слышно · ':'')+'≈ '+timeLabel(ms)+' · '+packetLabel(total),disabled:false,total,ms }
  } catch(e) {return {label:e.message,disabled:true}}
}
export function messageActions(ui,m) {
  const s=ui.chat.state, mine=m.from===s.me.id, list=m.routes||[]
  const multi=!!s.groups[m.chat]
  const lines=mine?list.map(r=>`<div class="detail-line"><strong>${h(labelOf(s,r.peer))}</strong><small>${h(routeLabel(r,Date.now()))}</small></div>
    <small>${partLabel(r.wires.length)} · ${r.attempts.reduce((n,i)=>n+i,0)} передач${r.mode!==undefined?' · '+profiles[r.mode].band:''}</small>`).join(''):
    `<small>${h(({qr:'QR-код',music:'Музыка',sound:'Звук',relay:'Через посредника'})[m.via])}${m.mode!==undefined?' · '+profiles[m.mode].band:''} · ${partLabel(m.total)}${m.combined?' · объединены повторы':''}</small>`
  return `<div class="msg-details"><p>${h(summary(m).slice(0,200))}</p>${lines}
    ${m.expires?`<small>Удалится ${h(new Date(m.expires).toLocaleString('ru-RU'))}</small>`:''}</div>
    <div class="items sheet-list">
    ${button('reply','Ответить','reply','plain',m.id)}
    ${m.file?button('save-file','Сохранить файл','download','plain',m.id):button('copy-text','Скопировать','copy','plain',m.id)}
    ${mine && !multi && list.length?button('show-qr','Показать QR','qr','plain',m.id):''}
    ${!mine?button('ack-qr','Показать QR подтверждения','qr','plain',m.id):''}
    ${mine && !multi && list[0]?.wires.length<=22?button('song-again','Записать в музыку','music','plain',m.id):''}
    ${mine && list.some(r=>!delivered(r))?button('retry','Повторить звуком','retry','plain',m.id):''}
    ${mine && list.some(r=>['waiting','queued'].includes(r.stage))?button('stop','Остановить отправку','cancel','plain',m.id):''}
    ${button('delete','Удалить у меня','erase','plain danger',m.id)}</div>`
}
