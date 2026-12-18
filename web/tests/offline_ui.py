"""Self-contained bundle, PWA cache, vault conflict and privacy checks, locally."""
from functools import partial
from http.server import SimpleHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from playwright.sync_api import sync_playwright,expect
import re
import hashlib
import base64

base=Path(__file__).resolve().parents[1]/'dist'
class Local(SimpleHTTPRequestHandler):
    def log_message(self,*args):
        pass
for document in (base/'guest.html',base/'site/index.html'):
    source=document.read_text(encoding='utf8')
    inline=re.search('<script>(.*?)</script>',source,re.S).group(1).encode()
    digest=base64.b64encode(hashlib.sha256(inline).digest()).decode()
    assert "'sha256-"+digest+"'" in source
    assert 'script src=' not in source
    assert 'connect-src \'none\'' in source

server=ThreadingHTTPServer(('127.0.0.1',0),partial(Local,directory=str(base/'site')))
Thread(target=server.serve_forever,daemon=True).start()
url='http://127.0.0.1:'+str(server.server_port)+'/'
try:
    with sync_playwright() as pw:
        browser=pw.chromium.launch(headless=True)
        ctx=browser.new_context(viewport={'width':390,'height':844},reduced_motion='reduce')
        p=ctx.new_page()
        requests=[]
        p.on('request',lambda r:requests.append(r.url))
        p.goto(url)
        expect(p.locator('#nav .tab')).to_have_count(4)
        p.evaluate('navigator.serviceWorker.ready.then(() => true)')
        p.locator('[data-action="name"]').click()
        secret='Личный профиль <b>тест</b>'
        p.locator('#name').fill(secret)
        p.locator('#sheet-form button').click()
        expect(p.locator('.name-tag')).to_contain_text(secret)
        assert not p.locator('.name-tag b').count()
        test=p.evaluate("""async() => {
          const db=await new Promise(r=>{const q=indexedDB.open('mayak.messages.2');q.onsuccess=()=>r(q.result)})
          const get=key=>new Promise(r=>{
            const q=db.transaction('safe').objectStore('safe').get(key)
            q.onsuccess=()=>r(q.result)
          })
          const key=await get('local-vault'), state=await get('state')
          const raw=new TextDecoder().decode(state.cipher)
          return [key.extractable,state.iv.length,raw.includes('Личный профиль'),Object.keys(state).sort()]
        }""")
        assert test==[False,12,False,['cipher','iv','rev']],test
        ctx.set_offline(True)
        p.reload()
        expect(p.locator('.name-tag')).to_contain_text(secret)
        other=ctx.new_page()
        other.goto(url)
        expect(other.locator('.name-tag')).to_contain_text(secret)
        p.locator('[data-action="name"]').click()
        p.locator('#name').fill('Старая вкладка')
        p.locator('#sheet-form button').click()
        expect(p.locator('#sheet-toast')).to_contain_text('одной вкладке')
        p.close()
        other.reload()
        expect(other.locator('.name-tag')).to_contain_text(secret)
        assert all(u.startswith(url) for u in requests),requests
        print('PASS: offline reload, AES-GCM vault and non-exportable key, escaped input, stale tab refused, no third-party requests')
        browser.close()
finally:
    server.shutdown()
    server.server_close()
