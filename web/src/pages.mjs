import { act,avatar,button,h,icon,labelOf,lighthouse,note,plural,row,section,summary,toggle } from './ui.mjs'
import { bestMode,policy,profiles,selectMode,timestamp,timeLabel } from './profiles.mjs'
import { delivered } from './delivery.mjs'

const tabs=[['chats','chat','Чаты'],['near','nearby','Рядом'],['air','signal','Эфир'],['settings','tune','Ещё']]
export const nav=tab=>tabs.map(([id,mark,title])=>
  `<button type="button" data-action="tab" data-id="${id}" class="tab" ${id===tab?'aria-current="page"':''}>${icon(mark,23)}<span>${title}</span></button>`).join('')
export const contacts=s=>Object.values(s.peers).filter(p=>p.verified)
export const threads=s=>[...contacts(s),...Object.values(s.groups)]
export const titleBar=(title,actions='')=>`<header class="heading"><h1>${h(title)}</h1>${actions}</header>`
export const radioButton=r=>act('radio',r.enabled&&!r.held?'mic':'muted',
  r.enabled?r.held?'Возобновить':'Выключить микрофон':'Включить микрофон',r.enabled&&!r.held?'live':'')
export const chip=(name,color='mint')=>`<span class="chip ${color}">${h(name)}</span>`
export function shortDate(value) {
  const d=new Date(value),now=new Date()
  if(d.toDateString()===now.toDateString()) return timestamp(value)
  return d.toLocaleDateString('ru-RU',{day:'numeric',month:'short'})
}
function thread(s,p,active) {
  const messages=s.messages.filter(m=>m.chat===p.id)
  const m=messages.at(-1), unseen=messages.filter(m=>!m.viewed && m.from!==s.me.id).length
  const label=m ? (m.from===s.me.id?'Вы · ':p.members?labelOf(s,m.from)+' · ':'')+summary(m) :
    p.members?plural(p.members.length,'участник','участника','участников'):'Ключ проверен · начните диалог'
  const meta=m?.routes?.length ? (m.routes.every(delivered)?icon('double',16):
    m.routes.some(q=>q.stage==='paused')?icon('info',15):icon('clock',14)):''
  return `<button class="thread ${p.id===active?'active':''}" type="button" data-action="open" data-id="${h(p.id)}">
    ${avatar(p)}<span class="row-main"><strong>${h(p.label)}</strong><small>${h(label)}</small></span>
    <span class="thread-right">${m?`<time>${shortDate(m.at)}</time>`:''}${unseen?`<b>${unseen}</b>`:meta}</span></button>`
}
export function threadList(s,filter='',active='') {
  const q=filter.trim().toLocaleLowerCase('ru')
  const last=new Map(s.messages.map(m=>[m.chat,m.at]))
  const found=threads(s).filter(p=>!q || p.label.toLocaleLowerCase('ru').includes(q) ||
    s.messages.some(m=>m.chat===p.id && summary(m).toLocaleLowerCase('ru').includes(q)))
  return found.length?found.sort((a,b)=>(last.get(b.id)||0)-(last.get(a.id)||0))
    .map(p=>thread(s,p,active)).join(''):note('Совпадений нет')
}
export function firstChat(s) {
  return `<div class="first">
    ${lighthouse()}
    <h2>Первый разговор</h2>
    <p>Покажите друг другу QR-коды. Сверьте цифры на двух экранах, чтобы начать защищённый чат.</p>
    <button class="name-tag" type="button" data-action="name">${avatar(s.me,'tiny')}<span>${h(s.me.label)}</span>${icon('pencil',15)}</button>
    <div class="btns">${button('card','Мой QR','qr','primary')}${button('scan','Сканировать','scan','secondary')}</div>
    ${button('near','Найти по звуку','nearby','ghost')}
  </div>`
}
export function chatList(ui) {
  const s=ui.chat.state
  const exists=threads(s).length
  const actions=(exists?act('search','search','Поиск'):'')+act('add','plus','Добавить','accent')
  return titleBar('Чаты',actions)+(exists?
    `<div class="scroll"><div class="line-tools">${button('card','Мой QR','qr','soft')}${button('scan','Сканировать','scan','soft')}</div>
      ${ui.search?`<label class="search">${icon('search',18)}<input id="query" placeholder="Имя или сообщение" value="${h(ui.query)}" aria-label="Поиск"></label>`:''}
      <div id="threads">${threadList(s,ui.query,ui.current)}</div></div>` :
    `<div class="scroll welcome">${firstChat(s)}</div>`)
}
export function nearPage(ui) {
  const s=ui.chat.state, now=Date.now(), active=s.settings.discoverUntil>now
  const nearby=Object.values(s.nearby).filter(p=>now-p.at<120000)
  return titleBar('Рядом',radioButton(ui.radio))+`<div class="scroll padded">
    <div class="radar ${active?'active':''}"><span></span><i></i><b>${icon('nearby',32)}</b></div>
    <h2 class="center">${active?'Ищем собеседников':'Знакомство по звуку'}</h2>
    <p class="note center">${active?'Включите поиск на втором устройстве. После обмена карточками сверьте код.':
      'На одну минуту устройства рядом смогут получить ваше имя и открытый ключ. Для поиска не нужны интернет и Bluetooth.'}</p>
    ${button('discover',active?'Остановить поиск':'Искать одну минуту',active?'cancel':'nearby',active?'secondary':'primary')}
    <small id="discovery-timer" class="timer center"></small>
    ${nearby.length?section('Устройства рядом',nearby.map(p=>row('choose-near','profile',p.label,
      s.peers[p.id]?.verified?'Уже в контактах':'Сверить код · '+(profiles[p.mode]?.band||'звук'),p.id)).join('')):''}
    ${section('По коду',row('card','qr','Моя карточка','Показать или скопировать')+
      row('scan','scan','Сканировать QR','Контакты, сообщения и квитанции')+
      row('paste','paste','Ввести код вручную','Из буфера обмена'))}
  </div>`
}
export const contactSelect=(s,id='')=>`<label class="field"><span>Получатель</span>
  <select id="target" aria-label="Получатель">${contacts(s).map(p=>`<option value="${h(p.id)}" ${id===p.id?'selected':''}>${h(p.label)}</option>`).join('')}</select></label>`
export function levelPanel(ui,compact=false) {
  const s=ui.chat.state
  const profile=s.settings.profile
  const peer=s.peers[ui.current]||contacts(s)[0]
  const mode=selectMode(peer,profile,0,Date.now())
  const band=profiles[mode].band
  const tag=profile==='auto'?'Только ультразвук':policy[profile]
  const o=ui.radio.status()
  return `<button type="button" data-action="${!ui.radio.enabled?'radio':compact?'diagnostics':'modes'}" class="monitor ${compact?'mini':''}" aria-label="${!ui.radio.enabled?'Включить приём':compact?'Подробный спектр':'Настроить профиль'}">
    <span class="monitor-top"><span>${profile==='audible'?icon('signal',16):icon('lock',14)}${h(tag)}</span>
    <b data-band>${h(band)}</b></span>
    <canvas class="scope" data-mode="${mode}" aria-label="Частотный спектр"></canvas>
    <span class="monitor-bottom"><span data-state>${h(o.title)}</span><span data-level>${compact?'Подробно':'48 кГц · PCM'}</span></span>
  </button>`
}
export function probeTable(probe) {
  const rows=probe.rows
  return `<div class="probe-grid"><span>Профиль</span><span>Ответы</span><span>Туда и обратно</span>
    ${profiles.slice(0,4).map((m,i)=>{
      const group=rows.filter(r=>r.mode===i)
      const good=group.filter(r=>r.status==='ok')
      const pending=group.find(r=>r.status==='waiting')
      const rtt=good.length ? good.reduce((n,r)=>n+r.rtt,0)/good.length : 0
      return `<strong class="${probe.winner===i?'good':''}">${h(m.title)}</strong><span>${good.length}/${group.length}</span><span>${rtt?timeLabel(rtt):pending?'Ждём':'—'}</span>`
    }).join('')}
  </div>`
}
export function airPage(ui) {
  const s=ui.chat.state, probe=s.probe, running=probe && !probe.finished
  return titleBar('Эфир',(ui.returnChat?act('return-chat','chat','Вернуться в чат'):'')+radioButton(ui.radio))+`<div class="scroll padded">
    <div class="scale" role="group" aria-label="Диапазон анализатора">${[['high','18–24 кГц'],['detail','20–23 кГц'],['all','Весь спектр']].map(([key,title])=>
      `<button type="button" data-action="scale" data-id="${key}" aria-pressed="${ui.meter.scale===key}">${title}</button>`).join('')}</div>
    ${levelPanel(ui)}
    <div class="caption"><span>История частот</span><span id="meter-rate"></span></div>
    <canvas class="waterfall" aria-label="История спектра микрофона"></canvas>
    <div id="meter-detail" class="metrics"></div>
    <div id="meter-recent" class="recent" hidden></div>
    <div class="btns">${button('radio',ui.radio.enabled?ui.radio.held?'Возобновить':'Остановить':'Слушать',ui.radio.enabled?'mic':'muted','secondary')}
    ${button('modes','Профили','tune','soft')}</div>
    ${probe?`<div class="probe"><div class="caption"><strong>${h(labelOf(s,probe.peer))}</strong>${h(probe.distance)}</div>
      ${probeTable(probe)}
      ${running?button('stop-test','Прервать','cancel','secondary'):
      note(probe.winner!==undefined?'Для этого направления выбран профиль «'+profiles[probe.winner].title+'».':'Ответов нет. Поднесите устройства ближе или используйте QR.')}</div>`:''}
    ${section('Проверка двух устройств',row('test','test','Проверить связь','4 частоты · оба направления')+
      row('results','file','Журнал замеров',s.tests.length?'Сохранено · '+s.tests.length:'Результатов пока нет'))}
    ${note('Проведите пальцем по графику, чтобы увидеть уровень на выбранной частоте. Шаг 46,875 Гц. Децибелы показывают уровень цифрового сигнала, а не громкость в помещении.')}
  </div>`
}
export function settings(ui) {
  const s=ui.chat.state,p=s.settings
  return titleBar('Ещё',act('about','info','О приложении'))+`<div class="scroll padded">
    <button type="button" class="who" data-action="name">${avatar(s.me,'big')}<span><strong>${h(s.me.label)}</strong><small>Имя на карточке</small></span>${icon('pencil',19)}</button>
    <div class="btns">${button('card','Мой QR','qr','secondary')}${button('guest','Для гостя','guest','soft')}</div>
    ${section('Связь',row('modes','signal','Передача звуком',policy[p.profile])+
      row('peak','tune','Амплитуда сигнала',p.peak?p.peak+' % цифровой шкалы':ui.bridge?'Авто · по громкости мультимедиа':'Авто · 4 % цифровой шкалы')+
      (ui.bridge?row('background','clock','Приём в фоне',ui.radio.timerEnd>Date.now()?'Таймер включён':'Только при открытом приложении'):'')+
      row('relay','relay','Передать дальше',p.relayUntil>Date.now()?'Ретрансляция включена':'Добровольный посредник')+
      row('music','music','Аудиооткрытка','Сообщение внутри записи')+
      row('group','group','Создать группу','До 6 участников'))}
    ${section('Конфиденциальность',row('toggle','double','Отправлять «Прочитано»','Когда сообщение видно на экране','read',toggle(p.read))+
      row('ttl','clock','Исчезающие сообщения',ttlLabel(p.ttl))+
      row('toggle','retry','Автоматическая досылка','Повторять только недостающее','retry',toggle(p.retry)))}
    ${section('Приложение',row('theme','sun','Оформление',({dark:'Тёмное',light:'Светлое',auto:'Как в системе'})[p.theme])+
      row('toggle','battery','Экономия заряда','Реже обновлять спектр','eco',toggle(p.eco))+
      row('toggle','signal','Спектр в чате','Частота и ход передачи','detail',toggle(p.detail))+
      (ui.bridge?row('home','back','Все способы передачи','QR, вспышки и открытый чат 1.x'):'')+
      row('about','shield','О защите и лицензиях','Маяк 2.0.0'))}
  </div>`
}
export const ttlLabel=t=>({0:'Не удалять',60:'1 минута',600:'10 минут',3600:'1 час',86400:'1 день'})[t]
export const pages={chats:chatList,near:nearPage,air:airPage,settings}
export function desktopWelcome() {
  return `<div class="blank">${lighthouse()}<h2>Маяк</h2><p>Выберите чат или добавьте собеседника.</p>
  <div class="btns">${button('add','Новый чат','plus')}${button('scan','Сканировать','scan','secondary')}</div></div>`
}
