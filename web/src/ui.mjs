// UI strings made from messages, device names, files and scanned fields always
// pass through h(). All event handlers are delegated; no inline script or URLs.
export const h = value => String(value??'').replace(/[&<>"']/g,c=>({
  '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'
})[c])
const paths={
  chat:'M20 15a4 4 0 0 1-4 4H9l-5 3V7a4 4 0 0 1 4-4h8a4 4 0 0 1 4 4v8ZM8 9h8M8 13h5',
  signal:'M3 10v4m4.5-8v12M12 3v18m4.5-14v10M21 10v4',
  profile:'M16 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM4 21a8 7 0 0 1 16 0',
  more:'M5 11a1 1 0 1 0 0 2 1 1 0 1 0 0-2Zm7 0a1 1 0 1 0 0 2 1 1 0 1 0 0-2Zm7 0a1 1 0 1 0 0 2 1 1 0 1 0 0-2Z',
  nearby:'M5 19a10 10 0 1 1 14 0M8 16a6 6 0 1 1 8 0M12 10a2 2 0 1 1 0 4 2 2 0 1 1 0-4Zm0 4v7',
  search:'M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0ZM16 16l5 5',
  qr:'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h3v3h4v4m-7 0v-2m7-5v-1',
  scan:'M3 8V5a2 2 0 0 1 2-2h3m8 0h3a2 2 0 0 1 2 2v3M3 16v3a2 2 0 0 0 2 2h3m8 0h3a2 2 0 0 0 2-2v-3M5 12h14',
  send:'M5 12h14M12 5l7 7-7 7',
  plus:'M5 12h14M12 5v14',
  down:'M6 9l6 6 6-6',
  arrow:'M9 5l7 7-7 7',
  back:'M19 12H5M12 5l-7 7 7 7',
  close:'M6 6l12 12M6 18 18 6',
  bell:'M5 9a7 7 0 0 1 14 0v5l2 3H3l2-3zM9 20q3 4 6 0',
  lock:'M8 10V7a4 4 0 1 1 8 0v3M6 10h12a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1ZM12 14v3',
  shield:'M12 2 4 5v6q0 7 8 11 8-4 8-11V5zM8.5 11.5l2.5 2.5 5-5',
  check:'M5 12l5 5 9-10',
  double:'M2 12l5 5 9-10M11.5 16.5l1 .5L22 7',
  mic:'M9 5a3 3 0 0 1 6 0v7a3 3 0 1 1-6 0zM5 10v2a7 7 0 1 0 14 0v-2M12 19v3',
  muted:'M9 5a3 3 0 0 1 6 0v6M5 10v2a7 7 0 0 0 12 5m2-4v-3M12 19v3M3 3l18 18',
  x:'M8 8l8 8m-8 0 8-8',
  clock:'M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18ZM12 7v5l3 2',
  group:'M13 8a3.5 3.5 0 1 1-7 0 3.5 3.5 0 1 1 7 0ZM2 20a7 6 0 0 1 14 0M16 5a3.5 3.5 0 0 1 0 6M18 14q4 1 4 6',
  music:'M9 18V5l11-2v13M9 9l11-2M9 18a3 2.5 0 1 1-6 0 3 2.5 0 1 1 6 0Zm11-2a3 2.5 0 1 1-6 0 3 2.5 0 1 1 6 0Z',
  copy:'M9 8h10a1 1 0 0 1 1 1v11H9zM15 5V3H4v12h2',
  paste:'M8 5H5v16h14V5h-3M9 3h6v4H9zM9 12h6M9 16h4',
  tune:'M3 7h3m4 0h11M3 17h11m4 0h3M10 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0Zm8 10a2 2 0 1 1-4 0 2 2 0 1 1 4 0Z',
  userAdd:'M13 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM2 20a7 6 0 0 1 14 0M19 7v6m-3-3h6',
  relay:'M8 6h12m-4-4 4 4-4 4M16 18H4m4-4-4 4 4 4M3 6h1m16 12h1',
  reply:'M9 5l-6 6 6 6v-4h2q7 0 10 6-1-10-10-10H9Z',
  retry:'M4 10a8 8 0 1 1 1 7M4 4v6h6',
  cancel:'M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20ZM9 9h6v6H9z',
  file:'M6 3h8l5 5v13H5V3zM13 3v6h6M9 14h6m-6 3h4',
  download:'M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4',
  erase:'M4 6h16M9 6V3h6v3m-9 0 1 15h10l1-15m-8 4v7m4-7v7',
  pencil:'M4 16 17 3l4 4L8 20l-5 1ZM14 6l4 4',
  guest:'M3 4h18v13H3zM8 21h8M12 17v4',
  star:'M12 2C11 9 9 11 2 12c7 1 9 3 10 10 1-7 3-9 10-10-7-1-9-3-10-10Z',
  sun:'M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0ZM12 2v2m0 16v2M2 12h2m16 0h2M5 5l1 1m12 12 1 1m0-14-1 1M6 18l-1 1',
  battery:'M3 7h16v10H3zM22 10v4M7 10v4m4-4v4',
  info:'M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20ZM12 11v5m0-9v.5',
  link:'M8 16l8-8M6 11l-2 2a5 5 0 0 0 7 7l2-2m5-5 2-2a5 5 0 0 0-7-7l-2 2',
  globe:'M12 2a10 10 0 1 0 0 20 10 10 0 1 0 0-20ZM2 12h20M12 2q-9 10 0 20 9-10 0-20Z',
  test:'M3 20h18M5 16v-2m5 2V9m5 7V5m5 11V2'
}
export function icon(name,size=22) {
  return `<svg class="icon" aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.85" stroke-linecap="round" stroke-linejoin="round"><path d="${paths[name]||paths.info}"/></svg>`
}
export function act(action,mark,label,extra='',id='') {
  return `<button type="button" class="icon-button ${extra}" data-action="${action}" data-id="${h(id)}" aria-label="${h(label)}" title="${h(label)}">${icon(mark)}</button>`
}
export function button(action,label,mark,cls='primary',id='') {
  return `<button type="button" class="btn ${cls}" data-action="${action}" data-id="${h(id)}">${mark?icon(mark,20):''}${h(label)}</button>`
}
export function row(action,mark,label,info='',id='',tail=null,cls='') {
  return `<button type="button" class="row ${cls}" data-action="${action}" data-id="${h(id)}"><span class="row-icon">${icon(mark)}</span><span class="row-main"><strong>${h(label)}</strong>${info?`<small>${h(info)}</small>`:''}</span>${tail===null?icon('arrow',17):tail}</button>`
}
export const toggle=(val)=>`<span class="switch ${val?'on':''}" aria-label="${val?'Включено':'Выключено'}"></span>`
export const note=(s)=>`<p class="note">${h(s)}</p>`
export const section=(title,body)=>`<h3 class="eyebrow">${h(title)}</h3><div class="items">${body}</div>`
export const labelOf=(s,id)=>s.groups[id]?.label||s.peers[id]?.label||'Контакт'
export const summary=m=>m.file?'Файл · '+m.file.name:m.text||''
export function avatar(item,size='') {
  const name=item?.label||'Маяк'
  const color=[...(item?.id||name)].reduce((acc,c)=>acc+c.codePointAt(0),0)%5
  const initials=name.split(/\s+/).slice(0,2).map(p=>Array.from(p)[0]||'').join('').toLocaleUpperCase('ru')
  return `<span class="avatar c${color} ${size}" aria-hidden="true">${item?.members?icon('group'):h(initials)}</span>`
}
export function plural(n,one,two,many) {
  const l=n%10
  return n+' '+(n%100>=11 && n%100<=14?many:l===1?one:l>=2 && l<=4?two:many)
}
export const packetLabel=n=>plural(n,'пакет','пакета','пакетов')
export const partLabel=n=>plural(n,'часть','части','частей')
export function lighthouse() {
  return `<svg class="lighthouse" viewBox="0 0 360 202" fill="none" aria-hidden="true">
    <defs>
      <radialGradient id="fog"><stop stop-color="#6fb8ac" stop-opacity=".29"/><stop offset="1" stop-color="#6fb8ac" stop-opacity="0"/></radialGradient>
      <linearGradient id="glow" x1="0" x2="1"><stop stop-color="#aefade" stop-opacity=".88"/><stop offset="1" stop-color="#aefade" stop-opacity="0"/></linearGradient>
      <linearGradient id="hill" x1="0" y1="0" x2="0" y2="1"><stop stop-color="#609d92"/><stop offset="1" stop-color="#254445"/></linearGradient>
    </defs>
    <ellipse cx="176" cy="106" rx="162" ry="105" fill="url(#fog)"/>
    <g stroke="#acf2dd" stroke-width=".8" opacity=".23">
      <circle cx="152" cy="78" r="37"/><circle cx="152" cy="78" r="64"/><circle cx="152" cy="78" r="94" stroke-dasharray="2 6"/>
    </g>
    <g fill="#e9ddff"><circle cx="62" cy="57" r="2"/><circle cx="208" cy="22" r="1.5"/><circle cx="108" cy="38" r="1"/><circle cx="274" cy="63" r="1.4"/>
    <path d="M253 24a14 14 0 1 0 14 21q-17 1-14-21"/><path d="m88 72 1 5 5 1-5 1-1 5-1-5-5-1 5-1zm142 30 1 5 5 1-5 1-1 5-1-5-5-1 5-1Z"/></g>
    <path d="M30 154 78 132l23 7 36-18 25 6 35 15 22-4 35 10 40-3 32 9Z" fill="#253b42"/>
    <g class="beam"><path d="M154 74 350 13v103L154 81Z" fill="url(#glow)"/></g>
    <path d="M113 159l13-16 30-10 34 8 24 22z" fill="url(#hill)"/>
    <path d="M144 86h16l8 60h-33Z" fill="#c6f7e7"/>
    <path d="M157 86h4l7 60h-10z" fill="#70baa9"/>
    <path d="m141 103 21-7 1 11-24 8zm-4 23 27-9 2 11-30 10z" fill="#5d5484"/>
    <path d="M140 85h24v4h-24zM141 71l11-9 11 9z" fill="#cdc1ff"/>
    <rect x="145" y="72" width="14" height="12" rx="2" fill="#fff3c9"/>
    <path d="M145 73v12m14-12v12m-7-24v-5m-3 89v-6a3 3 0 1 1 6 0v6" stroke="#1b3741" stroke-width="2.5"/>
    <g stroke="#8fdacc" stroke-linecap="round"><path d="M38 157h47l23 2h72l12-2h85m10 0h21" opacity=".7"/>
    <path d="M59 166h56m52 3h47m11-2h62m-178 9h67m19 4h42m-108 6h31" opacity=".45"/></g>
    <g class="fly" transform="translate(246 81) rotate(-8)"><rect width="52" height="34" rx="13" fill="#d2c4ff"/>
    <path d="M12 29v12l14-10" fill="#d2c4ff"/><path d="M14 17h1m10 0h1m10 0h1" stroke="#503e77" stroke-width="4" stroke-linecap="round"/></g>
  </svg>`
}
