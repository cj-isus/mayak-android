export const compactMs = [560,1120,3764,3764,280]
export const profiles = [
  { title:'Быстрый', band:'21,75 кГц', ms:752, hz:21750, modulation:'GMSK · 1500 симв/с' },
  { title:'Сбалансированный', band:'20,925 кГц', ms:1504, hz:20925, modulation:'GMSK · 750 симв/с' },
  { title:'Устойчивый', band:'20,63–21,33 кГц', ms:5556, hz:20977, modulation:'16-FSK · 195 тонов' },
  { title:'Верхняя полоса', band:'22,13–22,83 кГц', ms:5556, hz:22477, modulation:'16-FSK · 195 тонов' },
  { title:'Слышимый', band:'6 кГц', ms:376, hz:6000, modulation:'GMSK · 3000 симв/с' }
]
export const policy = {
  auto:'Авто · только тихие', range:'Максимальная дальность',
  fast:'Быстрый', balanced:'Сбалансированный', steady:'Устойчивый', upper:'Верхняя полоса',
  audible:'Максимальная скорость · слышно'
}
export const fixed = ['fast','balanced','steady','upper','audible']
export const quietOnly = m => Number.isInteger(m) && m>=0 && m<4
export const timeLabel = ms => (ms<60000 ? (ms/1000).toFixed(ms<10000?2:1).replace('.',',')+' с' :
  Math.floor(ms/60000)+' мин '+Math.round(ms%60000/1000)+' с')
export const timestamp = t => new Date(t).toLocaleTimeString('ru-RU',{hour:'2-digit',minute:'2-digit'})
export const initialStats = () => profiles.map(()=>({ attempts:0, ok:0, misses:0, incoming:0 }))
export function remember(peer, mode, kind, now, details={}) {
  const stat=peer.radio[mode]
  if (!stat) return
  stat[kind]++
  if (kind==='ok') {
    stat.streak=0
    stat.lastOk=now
    if (details.quality) stat.txQuality=details.quality
  }
  if (kind==='misses') stat.streak=(stat.streak||0)+1
  if (kind==='incoming') {
    stat.lastRx=now
    stat.rxQuality=details.quality
    stat.rxShift=details.offset
  }
}
export function bestMode(peer, now) {
  if (peer?.calibrated && now-peer.calibrated.at<86400000 &&
      quietOnly(peer.calibrated.mode) && (peer.radio[peer.calibrated.mode].streak||0)<2)
    return peer.calibrated.mode
  const working=[0,1,2,3].filter(i=>{
    const row=peer?.radio[i]
    return row?.lastOk && now-row.lastOk < 3600000 && (row.streak||0)<2
  })
  if (working.length) return working[0]
  return peer?.radio[0]?.streak>=2 ? 1 : 0
}
export function selectMode(peer,setting,attempt,now) {
  const chosen=fixed.indexOf(setting)
  if (chosen>=0) return chosen
  if (setting==='range') return [1,2,2,3][Math.min(3,attempt)]
  const first=bestMode(peer,now)
  return [first,...[0,1,2,3].filter(m=>m!==first && (first===0 || m!==0)),0][Math.min(3,attempt)]
}
export function playTime(count,mode) {
  return Math.max(0,count*profiles[mode].ms+(count-1)*90)
}
export function timeout(mode,back=mode) {
  return profiles[back].ms+840+(mode>=2?200:0)
}
export function expectedTime(count,mode,short=false) {
  if(count===1 && short) return compactMs[mode]
  return playTime(count,mode)+Math.max(0,Math.ceil(count/6)-1)*(profiles[mode].ms+450)
}
