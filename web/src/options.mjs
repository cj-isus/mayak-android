import { act,avatar,button,h,icon,labelOf,note,row,section } from './ui.mjs'
import { compactMs,fixed,policy,profiles,timeLabel } from './profiles.mjs'
import { chip,contactSelect,contacts,probeTable,ttlLabel } from './pages.mjs'

const options=(action,items,current)=>`<div class="items">${items.map(([id,label,info,mark])=>row(action,mark,label,info,id,
  String(current)===String(id)?icon('check'):'',String(current)===String(id)?'selected':'')).join('')}</div>`
export function modes(s) {
  return options('mode',[
    ['auto',policy.auto,'Сам выбирает частоту для каждой пары. Если ответ потерян, меняет профиль.','star'],
    ['range',policy.range,'До четырёх попыток с объединением повторов. Начинает с 20,925 кГц.','nearby'],
    ...profiles.map((m,i)=>[fixed[i],policy[fixed[i]],m.band+' · '+timeLabel(compactMs[i])+' или '+timeLabel(m.ms)+' · '+m.modulation,i===4?'bell':'signal'])
  ],s.settings.profile)+note('Первое время для короткой реплики до 8 байт, второе для полного пакета. Ответ считается отдельно. Ультразвук может быть слышен из-за особенностей динамика. Автоматический режим никогда не переходит на 6 кГц.')
}
export const powerOptions=(s,native)=>note('Системная громкость останется прежней. Для передачи рядом начните с небольшой амплитуды. Если сигнал не проходит, проверьте профиль и расположение устройств.')+
  options('output',[[0,'Автоматически',native?'Меньше при высокой громкости мультимедиа':'4 % цифровой шкалы','star'],
    ...[1,2,4,8,12,18].map(n=>[n,n+' %',n===1?'Для ближней проверки':n===18?'Максимальная амплитуда':'','signal'])],s.settings.peak)+
  note('Слышимый режим ограничен 2 %. Эти значения описывают цифровой сигнал, громкость у разных телефонов отличается.')
export const ttlSettings=s=>options('duration',[0,60,600,3600,86400].map(t=>[t,ttlLabel(t),'','clock']),s.settings.ttl)+
  note('Срок отсчитывается от отправки. Приложение удаляет сообщения при работе или следующем запуске. Часы устройств должны совпадать. Сохранённые копии остаются у получателя.')
export const themes=s=>options('set-theme',[['dark','Тёмное','','sun'],['light','Светлое','','sun'],['auto','Как в системе','','tune']],s.settings.theme)
export const timers=()=>note('Микрофон продолжит слушать при выключенном экране. Android покажет уведомление с кнопкой остановки. По истечении времени микрофон выключится.')+
  options('timer',[[5,'5 минут','','clock'],[15,'15 минут','','clock'],[30,'30 минут','','clock'],[0,'Только с открытым приложением','','mic']],-1)
export function attachments(ui) {
  const s=ui.chat.state,group=s.groups[ui.current]
  return `<div class="items">${row('send-sound','signal','Отправить звуком',policy[s.settings.profile])}
  ${group?'':row('send-qr','qr','Показать сообщение как QR','Тихо и без микрофона')+
    row('send-song','music','Записать в музыку','Выберите свою аудиозапись')+
    row('send-relay','relay','Через посредника','Один переход · до 15 минут')}
  ${row('file','file','Прикрепить файл','До 6 000 байт по звуку')}
  ${row('ttl','clock','Срок хранения',ttlLabel(s.settings.ttl))}
  ${row('modes','tune','Профиль передачи',policy[s.settings.profile])}</div>`
}
export function details(ui) {
  const s=ui.chat.state, item=s.groups[ui.current]||s.peers[ui.current]
  const last=item.radio?.filter(r=>r.incoming).sort((a,b)=>b.lastRx-a.lastRx)[0]
  const text=last?'Последний приём · '+last.rxQuality+' % совпавших бит':'Контакт проверен'
  return `<div class="profile-top">${avatar(item,'big')}<strong>${h(item.label)}</strong>
    <small>${item.members?'Копия шифруется для каждого участника':text}</small></div>
    ${item.members?section('Участники',item.members.map(id=>row('group-member','profile',id===s.me.id?'Вы':labelOf(s,id),
      id===s.me.id?'Это устройство':s.peers[id]?.verified?'Ключ проверен':'Добавьте этот контакт по QR',id)).join('')):
      `<div class="items">${row('fingerprint','shield','Сверить код защиты')+row('test','test','Проверить связь')+
        row('scan','scan','Сканировать QR','Принять сообщение или подтверждение')}</div>`}
    ${section('Настройки',row('modes','signal','Профиль передачи',policy[s.settings.profile])+
      row('ttl','clock','Срок хранения',ttlLabel(s.settings.ttl))+row('clear','erase','Очистить переписку','Только у меня')+
      (item.members?'':row('forget','close','Удалить контакт','','',null,'danger')))}`
}
export function createGroup(s) {
  return `<label class="field"><span>Название</span><input id="group-name" type="text" placeholder="Например, Свои" maxlength="32"></label>
    ${note('Выберите от двух до пяти контактов. Для ответов всем участникам нужно проверить ключи друг друга.')}
    <div class="items">${contacts(s).map(p=>`<label class="row check">${avatar(p,'tiny')}<span class="row-main">${h(p.label)}</span>
      <input type="checkbox" name="member" value="${h(p.id)}"></label>`).join('')}</div>
    ${button('create-group','Создать группу','group')}`
}
export function testSheet(s,id) {
  return `${note('На втором устройстве откройте «Маяк 2» и включите приём. Включите звук мультимедиа на комфортном уровне. Сначала измерьте расстояние между телефонами.')}
    ${contactSelect(s,id)}
    <label class="field"><span>Расстояние и условия</span><input type="text" id="distance" placeholder="1 м, на столе" maxlength="40"></label>
    <label class="field"><span>Попыток на профиль</span><select id="repeats">
    <option value="1">1 · быстрый обзор</option><option value="3">3 · сравнение</option><option value="5">5 · серия</option></select></label>
    ${note('Проверяются четыре ультразвуковых профиля. Успехом считается только зашифрованный ответ другого устройства.')}
    ${button('begin-test','Начать проверку','test')}`
}
export function results(s) {
  return s.tests.length ? button('export','Сохранить CSV','download','secondary')+
    s.tests.map(t=>`<div class="probe"><div class="caption"><strong>${h(labelOf(s,t.peer))}</strong>${h(t.distance)}</div>
      <small>${h(new Date(t.started).toLocaleString('ru-RU'))}</small>${probeTable(t)}</div>`).join(''):
    note('Здесь появятся завершённые проверки связи на разных расстояниях.')+button('test','Проверить связь','test')
}
export function relay(s) {
  const enabled=s.settings.relayUntil>Date.now()
  return note('По вашей команде телефон принимает закрытые пакеты, хранит их не более 15 минут и передаёт адресату за один переход. Можно перенести телефон в другое помещение. Оба участника должны знать друг друга.')+
    note('Ретранслятор видит время и количество пакетов. Текст открывает только получатель. Его зашифрованный ответ подтверждает доставку.')+
    (enabled?`<div class="probe">Принято пакетов · ${s.carry.length} <small id="relay-timer"></small></div>`:'')+
    button('toggle-relay',enabled?'Остановить и очистить':'Помогать 15 минут','relay',enabled?'secondary':'primary')+
    note('Для отправки своего сообщения выберите «Через посредника» по кнопке «+» внутри чата.')
}
export function about(ui) {
  return `<div class="profile-top">${icon('signal',46)}<strong>Маяк 2.0</strong><small>Защищённые чаты рядом</small></div>
    ${note('После личной сверки общего кода каждое направление получает собственный ключ AES-256-GCM. Для согласования используются ECDH P-256 и HKDF-SHA-256. Ключи пары постоянные. При компрометации устройства прошлые сообщения тоже могут стать доступны.')}
    ${note(ui.bridge?'История и ключ профиля хранятся на устройстве в зашифрованном виде под ключом Android Keystore.':'История зашифрована ключом этого браузера в IndexedDB. Удаление данных сайта или смена устройства лишит вас доступа к ключам.')}
    ${note('Служебные сигналы обнаружения передают короткое имя и открытый ключ. Приём не сохраняет звук микрофона. Индикатор доставки означает проверенный ответ. Статус прочтения включается по желанию.')}
    ${note('Открытый чат 1.x и прежние способы передачи не используют ключи личных чатов. «Маяк» не заменяет экстренную связь.')}
    ${button('notices','Лицензии компонентов','file','secondary')}`
}
