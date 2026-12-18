import { check, random, text, utf } from './bytes.mjs'

// A stale tab must never reserve a sequence on top of a newer snapshot.
// The revision check and encrypted record replacement share a transaction.
const conflict = 'Откройте «Маяк» в одной вкладке и перезагрузите страницу. Данные уже изменились.'
const keyName = 'local-vault'
const aad = utf('Mayak/2/local')
const wait = request => new Promise((resolve,reject) => {
  request.onsuccess=()=>resolve(request.result)
  request.onerror=()=>reject(request.error)
})
const committed = tx => new Promise((resolve,reject)=>{
  tx.oncomplete=resolve
  tx.onabort=()=>reject(tx.error || new Error(conflict))
  tx.onerror=()=>reject(tx.error || new Error('Не удалось сохранить данные'))
})
async function browserVault() {
  const request = indexedDB.open('mayak.messages.2',1)
  request.onupgradeneeded=()=>request.result.createObjectStore('safe')
  const db=await wait(request)
  db.onversionchange=()=>db.close()
  const fresh=await crypto.subtle.generateKey({name:'AES-GCM',length:256},false,['encrypt','decrypt'])
  const tx=db.transaction('safe','readwrite')
  const done=committed(tx)
  const store=tx.objectStore('safe')
  const [stored, row]=await Promise.all([wait(store.get(keyName)),wait(store.get('state'))])
  check(!row || stored,'Локальный ключ недоступен. История сохранена без изменений.')
  const key=stored || fresh
  if (!stored) store.add(key,keyName)
  await done
  const value=row ? JSON.parse(text(new Uint8Array(await crypto.subtle.decrypt(
    { name:'AES-GCM', iv:row.iv, additionalData:aad },key,row.cipher)))) : null
  let rev=row?.rev || 0
  check(!row || value.rev===rev,conflict)
  return {
    value,
    async save(data) {
      check(data.rev===rev+1,conflict)
      const iv=random(12)
      const cipher=await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:aad},key,utf(JSON.stringify(data)))
      const tx=db.transaction('safe','readwrite')
      const pending=committed(tx)
      const safe=tx.objectStore('safe')
      const current=await wait(safe.get('state'))
      if ((current?.rev||0)!==rev) tx.abort()
      else safe.put({iv,cipher,rev:data.rev},'state')
      await pending
      rev=data.rev
    }
  }
}

export async function makeVault(bridge) {
  check(globalThis.isSecureContext && crypto.subtle,'Откройте локальный файл, localhost или HTTPS для защищённого чата.')
  if (!bridge) return browserVault()
  const raw=bridge.load()
  check(raw!==null && raw!=='!','Ключ или хранилище недоступны. Прежняя история не изменена.')
  return {
    value:raw ? JSON.parse(raw) : null,
    async save(data) {
      const result=bridge.save(JSON.stringify(data),data.rev-1)
      check(result==='ok',result==='stale' ? conflict : 'Не удалось сохранить историю. Проверьте свободное место.')
    }
  }
}
