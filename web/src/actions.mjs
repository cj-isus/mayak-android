import { b64,bin,check,cleanName } from './bytes.mjs'
import { invitation,readCode,qrData,guestAddress } from './security.mjs'
import { policy } from './profiles.mjs'
import { act,avatar,button,h,icon,labelOf,note,row } from './ui.mjs'
import { contacts } from './pages.mjs'
import { messageActions } from './conversation.mjs'
import { about,attachments,createGroup,details,modes,powerOptions,relay,results,testSheet,themes,timers,ttlSettings } from './options.mjs'
import { copy,csv,displayCode,musicOperation,packetsToQr,save,scan,scanCanvas,selectFile } from './exchange.mjs'
import { musicSeconds } from './song.mjs'

const $=q=>document.querySelector(q)
const family=s=>`<div class="items">${s}</div>`
const textForm=(id,label,field,action,title,value='')=>`<form id="sheet-form" data-submit="${action}">
  <label class="field"><span>${h(label)}</span><input type="text" maxlength="40" id="${id}" placeholder="${h(field)}" value="${h(value)}" autocomplete="off"></label>
  <button type="submit" class="btn primary">${h(title)}</button></form>`
const approve=(ui,title,text,action,label,id='')=>ui.sheet(title,note(text)+button(action,label,null,'primary',id)+button('dismiss','Отмена',null,'ghost'))
const nameSheet=ui=>ui.sheet('Ваше имя',note('Это имя будет видно при знакомстве. Его можно изменить в любой момент.')+
  textForm('name','Имя для контактов','Как вас называть?','save-name','Сохранить',ui.chat.state.me.label))
const cardSheet=ui=>{
  const me=ui.chat.state.me
  displayCode(ui,'Мой QR · '+me.label,'Пусть собеседник отсканирует код. Затем отсканируйте его карточку и сравните цифры на двух экранах.',[invitation(me)],
    button('scan','Сканировать ответный QR','scan'))
}
const requireChat=ui=>{
  if(ui.current) return true
  ui.sheet('Нужен проверенный контакт',note('Создайте первый диалог, чтобы передавать зашифрованные сообщения.')+button('add','Добавить контакт','userAdd'))
  return false
}
export async function verifyPeer(ui,peer) {
  const code=await ui.chat.inspect(peer)
  ui.sheet('Сверьте код',`<div class="profile-top">${avatar(peer,'big')}<strong>${h(peer.label)}</strong></div>
    ${note('На обоих экранах должны совпасть все четыре группы цифр. Сравните их лично, прежде чем доверять контакту.')}
    <div class="digits">${code.split(' ').map(g=>`<span>${g}</span>`).join('')}</div>
    ${ui.chat.state.peers[peer.id]?.verified?button('open','Открыть диалог','chat','primary',peer.id):
    button('confirm','Код совпадает','shield')+button('my-answer','Показать мой QR','qr','secondary')}
    ${button('dismiss','Отмена',null,'ghost')}`)
  ui.pending={peer,code}
}
export async function decode(ui,code) {
  const value=await readCode(code)
  if(value.peer) return verifyPeer(ui,value.peer)
  return receiveCodes(ui,value.wires,'qr')
}
export async function receiveCodes(ui,wires,source) {
  let final,seen
  for (const raw of wires) {
    const event=await ui.chat.receive(raw,{source})
    if(event.status==='message' || event.status==='control') final=event
    if(event.status==='partial' || event.status==='duplicate') seen=event
  }
  if(final) {
    if(final.status==='message') {
      ui.navigate('chats',final.chat)
      if(source==='qr') ui.sheet('Сообщение принято',
        note('Покажите обратный код отправителю, чтобы он увидел подтверждение даже без звука.')+
        button('ack-qr','Показать подтверждение','qr','primary',final.id)+button('dismiss','К сообщению',null,'ghost'))
      else ui.notify('Открытка прочитана')
    } else {
      ui.dismiss()
      ui.notify('Подтверждение проверено')
    }
    return final
  }
  if (seen) {
    if(seen.status==='partial') {
      const field=$('#scan-note')
      if(field) field.textContent='Получено частей · '+seen.count+'/'+seen.total
      else ui.notify('Получено частей · '+seen.count+'/'+seen.total)
    } else if(!$('#scanner')) {
      ui.dismiss()
      ui.notify('Сообщение уже в истории')
    }
    return seen
  }
  throw new Error('Проверьте контакт, срок сообщения и устройство получателя')
}

export async function send(ui,method,file) {
  if(ui.busy || !requireChat(ui)) return
  const area=$('#compose textarea')
  const text=file?undefined:area.value
  if(!file && !text.trim()) {ui.dismiss();area.focus();ui.notify('Сначала введите сообщение');return}
  ui.busy=true
  try {
    const id=await ui.chat.compose(ui.current,{text,file,reply:ui.reply},method)
    if(!file && area.value===text) area.value=''
    ui.answer('',false)
    ui.dismiss()
    ui.measure()
    if(method==='sound'||method==='relay') ui.radio.prioritize()
    else if(method==='qr') await action(ui,'show-qr',id)
    else await action(ui,'song-again',id)
    requestAnimationFrame(()=>{const list=$('#history');if(list) list.scrollTop=list.scrollHeight})
  } finally {ui.busy=false}
}

function songPage(ui,wires) {
  const min=wires?musicSeconds(wires.length):0
  ui.sheet('Аудиооткрытка',note(wires ?
    'Выберите свою запись длительностью от '+min+' с до 2 мин 30 с. Мы встроим зашифрованное сообщение и проверим результат. Оригинал сохранится.':
    'Чтобы создать открытку, введите текст в личном чате и нажмите «+» → «Записать в музыку». Для чтения откройте файл или включите песню рядом.')+
    (wires?button('choose-song','Выбрать аудиозапись','music'):'')+
    family(row('read-song','file','Прочитать из файла','WAV или другой поддерживаемый формат')+
    row('hear-song','mic','Слушать музыку рядом','Обычный приём будет остановлен'))+
    note('Меняется спектр самой музыки, разница может быть слышна. Пережатие или фильтры могут повредить послание.'))
  ui.musicWires=wires
}
function welcomeGuest(ui) {
  const site=/^https:$/.test(location.protocol)&&!ui.bridge
  ui.sheet('Подключить гостя',note('На ноутбуке или втором телефоне можно открыть гостевую версию в браузере. После загрузки она работает без сети. Обменяйтесь QR-кодами, как при установке приложения.')+
    (ui.bridge?button('guest-file','Сохранить гостевой HTML','download')+button('host','QR для размещённой версии','globe','secondary'):
    site?button('guest-link','Показать ссылку как QR','qr'):button('card','Моя карточка','qr'))+
    note(ui.bridge?'В файле нет ваших данных. Передайте HTML любым удобным способом и откройте в браузере. Для iPhone удобнее заранее загрузить размещённую HTTPS-страницу.':
      'Браузер может изменить микрофон и аудиовыход. Отсоедините наушники перед отправкой. Вкладка должна оставаться открытой.'))
}
export async function action(ui,name,id) {
  const {chat:c,radio:r,bridge}=ui, s=c.state
  const m=s.messages.find(m=>m.id===id)
  const cfg=(options)=>c.configure(options)
  const contact=s.peers[ui.current]
  const setMode=async profile=>{
    r.pauseJob()
    await cfg({profile})
    if(r.enabled) r.listen()
    ui.dismiss()
    ui.notify('Профиль · '+policy[profile])
  }
  switch(name) {
    case 'tab':ui.returnChat='';return ui.navigate(id)
    case 'back':return ui.navigate('chats')
    case 'dismiss':return ui.dismiss()
    case 'home':return bridge?.close()
    case 'near':return ui.navigate('near')
    case 'open':
      if(s.peers[id]?.verified||s.groups[id]) ui.navigate('chats',id)
      return
    case 'search':
      ui.search=!ui.search;ui.query='';ui.keepDraft();ui.render();$('#query')?.focus();return
    case 'radio':
      if(r.enabled&&!r.held) r.off()
      else r.listen()
      return
    case 'add':return ui.sheet('Добавить',family(row('scan','scan','Сканировать QR')+
      row('card','qr','Показать мой QR')+row('near','nearby','Найти по звуку')+
      row('paste','paste','Вставить код')+row('group','group','Создать группу')+row('guest','guest','Подключить гостя')))
    case 'name':return nameSheet(ui)
    case 'save-name':
      await cfg({name:cleanName($('#name').value,'Маяк')})
      ui.dismiss();return
    case 'card':return cardSheet(ui)
    case 'my-answer': {
      const p=ui.pending
      displayCode(ui,'Мой QR','Дайте собеседнику отсканировать код. Затем вернитесь к сверке.',[invitation(s.me)],button('back-verify','Вернуться к сверке','back'))
      ui.pending=p
      return
    }
    case 'back-verify':return verifyPeer(ui,ui.pending.peer)
    case 'confirm': {
      const {peer,code}=ui.pending
      const contactId=await c.verify(peer,code)
      await cfg({discoverUntil:0})
      ui.navigate('chats',contactId)
      return
    }
    case 'scan':return scan(ui)
    case 'import-qr': {
      const file=await selectFile('image/*')
      if (!file) return
      check(file.size<=12*1024*1024,'Изображение слишком большое')
      const image=await createImageBitmap(file)
      const code=scanCanvas(document.createElement('canvas'),image,image.width,image.height)
      image.close()
      check(code,'На изображении нет читаемого QR-кода')
      return decode(ui,code)
    }
    case 'paste':return ui.sheet('Ввести код',
      `<label class="field"><span>Код «Маяка 2»</span><textarea rows="4" id="input-code" maxlength="3000" spellcheck="false" placeholder="M2.K.…"></textarea></label>`+
      button('paste-ok','Открыть код','send'))
    case 'paste-ok':return decode(ui,$('#input-code').value)
    case 'copy-code':await copy(ui.code);ui.notify('Код скопирован');return
    case 'save-qr': {
      const png=await new Promise(resolve=>$('#qr').toBlob(resolve,'image/png'))
      return save(bridge,'Маяк-QR.png',new Uint8Array(await png.arrayBuffer()),'image/png')
    }
    case 'discover': {
      const on=s.settings.discoverUntil<=Date.now()
      if(!on && r.tx?.kind==='discover') r.pauseJob()
      await cfg({discoverUntil:on?Date.now()+60000:0})
      if(on) r.prioritize()
      return
    }
    case 'choose-near':return verifyPeer(ui,s.nearby[id])
    case 'group':
      if(contacts(s).length<2) return ui.sheet('Группа',note('Для группы нужны хотя бы два проверенных контакта.')+button('add','Добавить контакт','userAdd'))
      return ui.sheet('Новая группа',createGroup(s))
    case 'create-group': {
      const members=[...document.querySelectorAll('input[name=member]:checked')].map(e=>e.value)
      const gid=await c.group($('#group-name').value.trim()||'Группа',members)
      ui.navigate('chats',gid)
      return
    }
    case 'group-member':
      if(id===s.me.id) return
      if(s.peers[id]?.verified) ui.navigate('chats',id)
      else await action(ui,'add')
      return
    case 'contact':return ui.sheet('О диалоге',details(ui))
    case 'fingerprint':return verifyPeer(ui,contact)
    case 'diagnostics':
      if (!r.enabled) { r.listen(); return }
      ui.returnChat=ui.current;ui.navigate('air');return
    case 'return-chat':ui.navigate('chats',ui.returnChat);ui.returnChat='';return
    case 'attach':return ui.sheet('Способ отправки',attachments(ui))
    case 'message':if(m) ui.sheet('Сообщение',messageActions(ui,m));return
    case 'reply':ui.dismiss();ui.answer(id);return
    case 'unreply':return ui.answer('')
    case 'file': {
      ui.dismiss()
      const file=await selectFile('*/*')
      if(!file) return
      check(file.size>0 && file.size<=6000,'Файл должен быть от 1 до 6 000 байт. Для больших файлов используйте передачу по QR в главном меню.')
      const payload={name:cleanName(file.name,'Файл'),content:b64(new Uint8Array(await file.arrayBuffer()))}
      ui.sheet('Отправить файл',note(payload.name+' · '+file.size+' байт. Передача займёт несколько пакетов. Оставьте оба устройства рядом.')+
        button('file-ok','Отправить звуком','signal')+button('dismiss','Отмена',null,'ghost'),()=>{ui.file=null})
      ui.file=payload
      return
    }
    case 'file-ok':return send(ui,'sound',ui.file)
    case 'save-file':return save(bridge,m.file.name,bin(m.file.content),'application/octet-stream')
    case 'send-sound':return send(ui,'sound')
    case 'send-qr':return send(ui,'qr')
    case 'send-song':return send(ui,'music')
    case 'send-relay':return approve(ui,'Передать через посредника',
      'Третьему устройству нужно включить ретрансляцию. Оно сможет переслать зашифрованное сообщение один раз в пределах 15 минут. Сигнал посредника ещё не подтверждает доставку.','relay-ok','Передать')
    case 'relay-ok':return send(ui,'relay')
    case 'copy-text':await copy(m.text);ui.dismiss();ui.notify('Сообщение скопировано');return
    case 'stop':r.pauseJob(id);await c.stop(id);ui.dismiss();return
    case 'retry':await c.retry(id);ui.dismiss();r.prioritize();return
    case 'delete':r.pauseJob(id);await c.remove(id);ui.dismiss();return
    case 'clear':return approve(ui,'Очистить переписку?','Удалятся все ваши сообщения в этом диалоге, включая очередь. У собеседника останутся его копии.','do-clear','Очистить')
    case 'do-clear':r.pauseJob();await c.clearHistory(ui.current);ui.dismiss();return
    case 'forget':return approve(ui,'Удалить контакт?','Личная переписка и очередь для этого контакта будут удалены. Для нового чата понадобится повторная сверка.','do-forget','Удалить')
    case 'do-forget':
      r.pauseJob();await c.forget(ui.current);ui.drafts.delete(ui.current);ui.current='';ui.navigate('chats');return
    case 'show-qr':
      return displayCode(ui,'Сообщение по QR','Пусть получатель отсканирует код и покажет QR подтверждения. Повторный приём не создаст копию.',packetsToQr(m.routes[0].wires),button('scan','Сканировать ответ','scan'))
    case 'ack-qr':return displayCode(ui,'Подтверждение','Отправитель может считать этот код без звука.',[qrData([await c.answerCode(id)])])
    case 'music':return songPage(ui)
    case 'song-again':return songPage(ui,m.routes[0].wires)
    case 'choose-song':return musicOperation(ui,'encode',ui.musicWires)
    case 'read-song':return musicOperation(ui,'file')
    case 'hear-song':return musicOperation(ui,'mic')
    case 'download-song':return save(bridge,'Маяк — открытка.wav',ui.song,'audio/wav')
    case 'guest':return welcomeGuest(ui)
    case 'guest-file':return bridge.guest()
    case 'host':
      return ui.sheet('Адрес гостевой версии',note('Если вы разместили гостевую версию на своём сайте, введите его адрес. «Маяк» только создаст QR и не будет открывать сайт.')+
        '<label class="field"><span>Адрес HTTPS</span><input type="url" id="host-url" placeholder="https://…" maxlength="360" autocomplete="off"></label>'+
        button('guest-link','Создать QR','qr'))
    case 'guest-link': {
      const address=guestAddress(bridge?$('#host-url').value:location.origin+location.pathname,s.me)
      return displayCode(ui,'Гостевая ссылка','Страница '+new URL(address).hostname+' получит имя и публичный ключ. Используйте только свою доверенную версию. Для первой загрузки нужен интернет.',[address])
    }
    case 'scale':ui.meter.setScale(id);ui.refresh();return
    case 'modes':return ui.sheet('Передача звуком',modes(s))
    case 'peak':return ui.sheet('Амплитуда сигнала',powerOptions(s,!!bridge))
    case 'output':await cfg({peak:Number(id)});ui.dismiss();return
    case 'mode':
      if(id==='audible') return approve(ui,'Слышимый режим','Этот сигнал на частоте 6 кГц слышен. Отключите наушники и выберите комфортную громкость. Профиль включится только для этой сессии.','audible-ok','Включить слышимый режим')
      return setMode(id)
    case 'audible-ok':return setMode('audible')
    case 'theme':return ui.sheet('Оформление',themes(s))
    case 'set-theme':await cfg({theme:id});ui.dismiss();return
    case 'ttl':return ui.sheet('Срок новых сообщений',ttlSettings(s))
    case 'duration':await cfg({ttl:Number(id)});ui.dismiss();return
    case 'toggle':
      await cfg({[id]:!s.settings[id]})
      if(id==='eco' && r.enabled) r.listen()
      return
    case 'background':return ui.sheet('Приём в фоне',timers())
    case 'timer':ui.dismiss();return r.background(Number(id))
    case 'relay':return ui.sheet('Ретрансляция',relay(s))
    case 'toggle-relay': {
      const on=s.settings.relayUntil<=Date.now()
      if(!on && r.tx?.kind==='relay') r.pauseJob()
      await cfg({relayUntil:on?Date.now()+900000:0})
      ui.dismiss()
      if(on) r.listen()
      return
    }
    case 'test':
      if(!contacts(s).length) return requireChat(ui)
      return ui.sheet('Проверить связь',testSheet(s,ui.current||ui.returnChat))
    case 'begin-test': {
      const target=$('#target').value, distance=$('#distance').value.trim()
      check(distance,'Укажите реальную дистанцию или положение телефонов')
      await c.startProbe(target,distance,Number($('#repeats').value))
      ui.navigate('air');r.prioritize();return
    }
    case 'stop-test':if(r.tx?.type===5) r.pauseJob();return c.stopProbe()
    case 'results':return ui.sheet('Журнал замеров',results(s))
    case 'export':return save(bridge,'Маяк — замеры.csv',csv(s),'text/csv')
    case 'about':return ui.sheet('О приложении',about(ui))
    case 'notices':return ui.sheet('Лицензии',`<pre class="licenses">${h(MAYAK_NOTICES)}</pre>`)
  }
}
