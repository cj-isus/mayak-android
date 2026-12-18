const CACHE='mayak2-__VERSION__'
const ASSETS=['./','./index.html','./manifest.webmanifest','./mark.svg']
self.addEventListener('install',e=>e.waitUntil(caches.open(CACHE).then(c=>c.addAll(ASSETS)).then(()=>self.skipWaiting())))
self.addEventListener('activate',e=>e.waitUntil(caches.keys().then(keys=>Promise.all(
  keys.filter(k=>k.startsWith('mayak2-') && k!==CACHE).map(k=>caches.delete(k))
)).then(()=>self.clients.claim())))
self.addEventListener('fetch',e=>{
  if(e.request.method!=='GET') return
  const allowed=ASSETS.map(v=>new URL(v,self.registration.scope).href)
  if(allowed.includes(e.request.url)) e.respondWith(caches.open(CACHE).then(async c=>(await c.match(e.request))||fetch(e.request)))
})
