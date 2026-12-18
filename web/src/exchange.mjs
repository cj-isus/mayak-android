import qrcode from 'qrcode-generator'
import jsQR from 'jsqr'
import { b64,bin,check,utf } from './bytes.mjs'
import { qrData } from './security.mjs'
import { button,h,note } from './ui.mjs'
import { profiles } from './profiles.mjs'
import { audioContext,captureNode,workerFrom } from './browser-radio.mjs'

export function drawCode(canvas,code) {
  const qr=qrcode(0,'M')
  qr.addData(code,'Byte')
  qr.make()
  const n=qr.getModuleCount(),side=(n+8)*8
  canvas.width=canvas.height=side
  const g=canvas.getContext('2d')
  g.fillStyle='#fff'
  g.fillRect(0,0,side,side)
  g.fillStyle='#091c1c'
  for(let i=0;i<n;i++) for(let j=0;j<n;j++)
    if(qr.isDark(i,j)) g.fillRect((j+4)*8,(i+4)*8,8,8)
}
export function displayCode(ui,title,description,groups,actions='') {
  let index=0, timer
  ui.sheet(title,`<div class="code-wrap"><canvas id="qr" aria-label="QR-код"></canvas></div>
    <div id="step" class="center"></div>${note(description)}
    ${actions}<div class="btns">${button('copy-code','Скопировать','copy','secondary')}
    ${button('save-qr','Сохранить','download','secondary')}</div>`,()=>clearInterval(timer))
  const paint=()=>{
    ui.code=groups[index]
    drawCode(document.querySelector('#qr'),ui.code)
    if(groups.length>1) {
      document.querySelector('#step').textContent='Код '+(index+1)+' из '+groups.length
      index=(index+1)%groups.length
    }
  }
  paint()
  if(groups.length>1) timer=setInterval(paint,700)
}
export function packetsToQr(wires) {
  const groups=[]
  for(let n=0;n<wires.length;n+=6) groups.push(qrData(wires.slice(n,n+6)))
  return groups
}
export function scanCanvas(canvas,source,width,height) {
  const factor=Math.min(1,1100/Math.max(width,height))
  canvas.width=Math.round(width*factor)
  canvas.height=Math.round(height*factor)
  const g=canvas.getContext('2d',{willReadFrequently:true})
  g.drawImage(source,0,0,canvas.width,canvas.height)
  const image=g.getImageData(0,0,canvas.width,canvas.height)
  return jsQR(image.data,image.width,image.height,{inversionAttempts:'dontInvert'})?.data
}
export async function scan(ui) {
  let alive=true,video,stream,timer
  ui.sheet('Сканировать QR',`<div class="reader"><video id="scanner" playsinline muted></video><span></span></div>
    <p class="note" role="status" id="scan-note">Наведите камеру на QR-код «Маяка 2».</p>
    <div class="btns">${button('import-qr','Из файла','file','secondary')}${button('paste','Ввести код','paste','secondary')}</div>`,()=>{
    alive=false
    clearTimeout(timer)
    stream?.getTracks().forEach(t=>t.stop())
    if(video) video.srcObject=null
  })
  video=document.querySelector('#scanner')
  const note=document.querySelector('#scan-note')
  try {
    stream=await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:'environment'},width:{ideal:1280}},audio:false})
    if(!alive) {stream.getTracks().forEach(t=>t.stop());return}
    video.srcObject=stream
    await video.play()
    const canvas=document.createElement('canvas')
    let previous=''
    const frame=async()=>{
      if(!alive) return
      if(video.readyState>=2 && video.videoWidth) {
        try {
          const code=scanCanvas(canvas,video,video.videoWidth,video.videoHeight)
          if (code && code!==previous) {
            previous=code
            const result=await ui.decode(code)
            if(result?.status==='partial') note.textContent='Получено частей · '+result.count+'/'+result.total
          }
          if(!code) previous=''
        } catch {note.textContent='Не удалось прочитать. Проверьте код и повторите.'}
      }
      if(alive) timer=setTimeout(frame,150)
    }
    await frame()
  } catch {
    note.textContent='Камера недоступна. Выберите изображение или вставьте код.'
    video.parentElement.hidden=true
  }
}

export function selectFile(accept) {
  return new Promise(resolve=>{
    const f=document.createElement('input')
    f.type='file'
    f.accept=accept
    f.addEventListener('change',()=>resolve(f.files[0]),{once:true})
    f.addEventListener('cancel',()=>resolve(null),{once:true})
    f.click()
  })
}
export async function save(bridge,filename,content,type) {
  const data=typeof content==='string'?utf(content):content
  if (bridge) {
    check(bridge.beginExport(filename,type),'Другой файл уже сохраняется')
    for(let i=0;i<data.length;i+=131072) {
      check(bridge.appendExport(b64(data.subarray(i,i+131072))),'Не удалось подготовить файл')
      if(i%(1024*1024)===0) await new Promise(r=>setTimeout(r,0))
    }
    bridge.endExport()
    return
  }
  const link=document.createElement('a')
  link.href=URL.createObjectURL(new Blob([data],{type}))
  link.download=filename
  link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),30000)
}
export async function copy(value) {
  if(navigator.clipboard?.writeText) {
    try {await navigator.clipboard.writeText(value);return} catch {}
  }
  const field=document.createElement('textarea')
  field.value=value
  ;(document.querySelector('dialog[open]')||document.body).append(field)
  field.select()
  const ok=document.execCommand('copy')
  field.remove()
  check(ok,'Копирование запрещено браузером')
}
export function csv(s) {
  const quote=v=>{
    let str=String(v??'')
    if(/^[\s]*[+=@-]/.test(str)) str="'"+str
    return '"'+str.replace(/"/g,'""')+'"'
  }
  const all=[['Начало UTC','Условия','Профиль','Частота','Доставка','Туда и обратно, мс','Совпадение туда, %','Совпадение обратно, %','Обратный профиль']]
  for(const test of s.tests) for(const r of test.rows) all.push([new Date(test.started).toISOString(),
    test.distance,profiles[r.mode].title,profiles[r.mode].band,r.status==='ok'?'Есть ответ':'Нет ответа',
    r.rtt,r.quality,r.returnQuality,profiles[r.returnMode]?.title])
  return '\uFEFF'+all.map(row=>row.map(quote).join(';')).join('\r\n')
}
export async function musicOperation(ui,op,wires) {
  const mic=op==='mic'
  let closed=false,worker,ctx,stream,rec,finished=false
  let file
  if(!mic) {
    file=await selectFile('audio/*')
    if(!file) return
    check(file.size>0 && file.size<=64*1024*1024,'Выберите аудиофайл до 64 МБ')
  }
  const stop=()=>{
    closed=true
    worker?.terminate()
    rec?.port?.close()
    stream?.getTracks().forEach(t=>t.stop())
    ctx?.close().catch(()=>{})
  }
  ui.sheet(mic?'Слушаем музыку':op==='encode'?'Запись в музыку':'Открываем запись',
    `<div class="song-bars" aria-hidden="true">${'<i></i>'.repeat(22)}</div>
      <p class="note center" id="song-status" role="status">${mic?'Включите песню на втором устройстве':'Готовим запись…'}</p>
      ${button('dismiss','Остановить','cancel','secondary')}`,stop)
  const status=document.querySelector('#song-status')
  const failure=err=>{
    if(closed) return
    stop()
    ui.sheet('Аудиооткрытка',note(err?.message||err||'Не удалось прочитать запись')+button('music','К музыке','music','secondary'))
  }
  try {
    worker=workerFrom(MAYAK_MUSIC_WORKER)
    worker.onerror=()=>failure('Не удалось запустить обработку записи')
    worker.onmessage=async({data})=>{
      if(closed || finished) return
      try {
        if(data.type==='error') failure(data.message)
        if(data.type==='progress') {
          const label={scan:'Ищем послание',mix:'Встраиваем сообщение',verify:'Сверяем готовый WAV',sync:'Нашли начало сообщения'}
          status.textContent=label[data.phase]+(typeof data.value==='number' && data.value?' · '+Math.round(data.value*100)+' %':'…')
        }
        if(data.type==='encoded') {
          finished=true
          const bytes=data.bytes
          ui.sheet('Запись проверена',`<div class="success">✓</div>${note('«Маяк» прочитал все пакеты из готового WAV. Передайте этот файл без дополнительного сжатия. Получателю понадобится ваш проверенный контакт.')}
            ${button('download-song','Сохранить WAV','download')}`,()=>{ui.song=null})
          ui.song=bytes
        }
        if(data.type==='read') {
          finished=true
          check(data.wires,'Послание в записи не найдено')
          await ui.receiveCodes(data.wires.map(raw=>bin(raw,48)),'music')
        }
      } catch(e) {failure(e)}
    }
    if(mic) {
      ui.radio.off()
      ctx=audioContext()
      await ctx.resume()
      stream=await navigator.mediaDevices.getUserMedia({audio:{autoGainControl:false,noiseSuppression:false,echoCancellation:false}})
      if(closed) {stop();return}
      const source=ctx.createMediaStreamSource(stream),gain=ctx.createGain()
      gain.gain.value=0
      gain.connect(ctx.destination)
      rec=await captureNode(ctx,chunk=>{
        if(closed) return
        const samples=Float32Array.from(chunk,v=>v/32768)
        worker.postMessage({op:'mic',samples},[samples.buffer])
      })
      if(closed) {stop();return}
      source.connect(rec);rec.connect(gain)
      return
    }
    const audio=new OfflineAudioContext(2,1,48000)
    const decoded=await audio.decodeAudioData(await file.arrayBuffer())
    if(closed) return
    check(decoded.duration<=150,'Выберите запись до 2 мин 30 с')
    check(decoded.numberOfChannels<=2,'Нужна запись в моно или стерео')
    const channels=Array.from({length:decoded.numberOfChannels},(_,i)=>decoded.getChannelData(i).slice())
    worker.postMessage({op,wires,channels},channels.map(c=>c.buffer))
  } catch(e) {
    failure(e.name==='NotAllowedError'?'Разрешите микрофон для чтения с динамика':e)
  }
}
