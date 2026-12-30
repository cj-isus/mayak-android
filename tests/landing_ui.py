"""Browser acceptance for the stand-alone landing page and the hosted guest."""
import argparse
from functools import partial
from hashlib import sha256
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright,expect

parser=argparse.ArgumentParser(description="Check the app directory produced by publish.py and the film encoding step.")
parser.add_argument('--site',type=Path,required=True)
parser.add_argument('--captures',type=Path)
args=parser.parse_args()
site=args.site.resolve()
apk_hash='d4e58449544a0e0dfad61d86d1cd46cb5cb1780b48c35f114dc2d0432f457b12'
movie_hash='69e6f33eb252af2a62b621c2bbb9996ab9784ba490cbd9a432cfe95ef4344526'
apk_name='Mayak-2.1.0-rustore.apk'
assert sha256((site/'mayak.mp4').read_bytes()).hexdigest()==movie_hash
for name in (apk_name,'mayak-2.apk'):
    assert sha256((site/name).read_bytes()).hexdigest()==apk_hash
    assert (site/(name+'.sha256')).read_text().strip()==apk_hash+'  '+name
assert sha256((site/'guest.html').read_bytes()).hexdigest()=='bbc6e49fac0ca31de081dc3f3457c5a5e8143690003d21ac4843478b783cc340'
assert '__VERSION__' not in (site/'chat/sw.js').read_text('utf-8')

class Local(SimpleHTTPRequestHandler):
    def log_message(self,*args):
        pass
    def copyfile(self,*args):
        try:
            super().copyfile(*args)
        except (BrokenPipeError,ConnectionResetError,ConnectionAbortedError):
            pass

def check_layout(page):
    widths=(320,350,360,375,388,389,390,412,430,480,520,521,620,740,741,768,820,920,921,1024,1110,1111,1280,1366,1440,1600,1920,2560)
    for w in widths:
        page.set_viewport_size({'width':w,'height':844 if w<992 else 900})
        problems=page.evaluate("""() => {
          const box=s=>document.querySelector(s).getBoundingClientRect()
          const check=[]
          if (document.documentElement.scrollWidth>innerWidth) check.push('root overflow')
          const hit=(a,b)=>a.x<b.right&&a.right>b.x&&a.y<b.bottom&&a.bottom>b.y
          for(const [a,b] of [['.logo','.guest'],['.ask','.intro > p'],['.answer','.intro > p'],
               ['h1','.ask'],['.meta','.ask'],['.meta','.actions'],['.intro .primary','.watch'],['.ask','.answer']])
            if(hit(box(a),box(b))) check.push(a+'/'+b)
          for(const s of ['.watch','.guest','.store-link','h1','.intro .primary','.arrows','footer .pill','.logo'])
            if(box(s).x<0||box(s).right>innerWidth+1)check.push(s+' outside')
          const store=box('.store-link')
          if (store.height<44||store.width<44) check.push('small RuStore target')
          if (store.bottom>innerHeight||store.top<0) check.push('RuStore below the fold')
          if (!document.elementFromPoint(store.x+store.width/2,store.y+store.height/2)?.closest('.store-link')) check.push('RuStore covered')
          const h=box('.horizon'),s=box('.scene')
          if(h.top>s.top+1||h.bottom<s.bottom-1||h.right<s.right-1||h.left>s.left+1)check.push('short background')
          if(box('.guest').height>55)check.push('header wrap')
          if (box('nav').width && (hit(box('nav'),box('.guest')) || hit(box('nav'),box('.logo')))) check.push('navigation overlap')
          for (const other of ['.step-copy','.release-title','.sound-help','label[for=step-progress]']) {
            if (hit(box('.handset'),box(other))) check.push('handset overlap with '+other)
          }
          for(const el of document.querySelectorAll('.sequence label, .intro .primary, .meta, .sound-help, nav a, .resources')) {
            if(el.offsetWidth && el.scrollWidth>el.clientWidth+2)check.push('clipped '+el.textContent)
          }
          if (Math.abs(box('.zoom-sound').width-box('.handset').width)>2) check.push('zoom target wider than phone')
          return check
        }""")
        assert not problems,(w,problems)
    print('Layout OK',len(widths),'widths',flush=True)

def run(browser,location,mobile):
    ctx=browser.new_context(viewport={'width':390,'height':844} if mobile else {'width':1366,'height':768},
        reduced_motion='reduce',locale='ru-RU',is_mobile=mobile,has_touch=mobile)
    p=ctx.new_page()
    p.set_default_timeout(16000)
    errors=[]
    network=[]
    p.on('pageerror',lambda error:errors.append(str(error)))
    p.on('console',lambda msg:errors.append(msg.text[:240]) if msg.type=='error' else None)
    ctx.on('request',lambda r:network.append(r.url))
    p.goto(location)
    p.evaluate('document.fonts.ready')
    assert p.evaluate("document.fonts.check('650 26px Onest') && document.fonts.check('580 28px Unbounded')")
    if not mobile:
        check_layout(p)
        p.set_viewport_size({'width':1366,'height':768})
    assert not any(url.endswith(('mayak.mp4','film.mp4','.apk')) for url in network)
    expect(p.locator('.meta')).to_contain_text('2.1.0')
    expect(p.locator('#step-progress')).to_be_checked()
    for stage in ('plan','progress','played'):
        p.locator('label[for=step-'+stage+']').click()
        expect(p.locator('#step-'+stage)).to_be_checked()
        expect(p.locator('.step-copy .at-'+stage)).to_be_visible()
        assert p.locator('.step-copy>div:visible').count()==1
        assert p.locator('.handset img:visible').count()==1
        picture=p.locator('.handset .at-'+stage)
        assert picture.evaluate('async img=>{await img.decode();return img.naturalWidth===810}')
    p.locator('#step-played').focus()
    p.keyboard.press('ArrowLeft')
    expect(p.locator('#step-progress')).to_be_checked()
    p.locator('.zoom-sound').click()
    expect(p.locator('#counter')).to_have_text('2 / 3')
    expect(p.locator('#view-title')).to_have_text('Передача')
    p.keyboard.press('ArrowRight')
    expect(p.locator('#view-title')).to_have_text('Статус')
    p.locator('[data-step="1"]').click()
    expect(p.locator('#view-title')).to_have_text('Набор')
    p.keyboard.press('Escape')
    expect(p.locator('#step-plan')).to_be_checked()
    expect(p.locator('.zoom-sound')).to_be_focused()
    p.locator('label[for=step-progress]').click()
    if args.captures:
        args.captures.mkdir(parents=True,exist_ok=True)
        variant='mobile' if mobile else 'desktop'
        for name in ('hero','release','screens'):
            panel=p.locator('.'+name)
            panel.scroll_into_view_if_needed()
            panel.evaluate('''panel => Promise.all(Array.from(panel.querySelectorAll("img"))
                .filter(img => img.getBoundingClientRect().left < innerWidth && img.getBoundingClientRect().right > 0)
                .map(img => Promise.race([img.decode(),new Promise(resolve=>setTimeout(resolve,3000))])))''')
            panel.screenshot(path=str(args.captures/(variant+'-'+name+'.png')),animations='disabled')
    for sel in ('.intro .primary','footer .primary'):
        with p.expect_download() as save:
            p.locator(sel).click()
        item=save.value
        assert item.suggested_filename==apk_name and not item.failure()
        assert sha256(item.path().read_bytes()).hexdigest()==apk_hash
    print('Signed downloads and step controls OK',flush=True)
    for target in ('.watch','.trailer'):
        p.locator(target).click()
        expect(p.locator('#movie')).to_be_visible()
        p.wait_for_function('document.querySelector("video").currentTime > .1')
        v=p.locator('video')
        assert v.evaluate('v=>[v.duration,v.videoWidth,v.videoHeight,v.muted]')==[10,720,1280,False]
        if target=='.watch':
            if mobile:
                p.wait_for_function('document.querySelector("video").ended',timeout=35000)
                assert v.evaluate('v=>v.currentTime===10')
                print('Full film reached 10 s',flush=True)
            p.keyboard.press('Escape')
            expect(p.locator(target)).to_be_focused()
        else:
            p.locator('#movie [data-close]').click()
        expect(p.locator('#movie')).not_to_be_visible()
        p.wait_for_function('document.querySelector("video").paused && document.querySelector("video").currentTime < .02')
    fwd=p.locator('[data-scroll="1"]')
    back=p.locator('[data-scroll="-1"]')
    assert p.locator('.shot').count()==12
    for i in range(14):
        if fwd.is_disabled():break
        fwd.click()
        p.evaluate('new Promise(done=>requestAnimationFrame(()=>requestAnimationFrame(done)))')
    assert fwd.is_disabled() and back.is_enabled()
    back.click()
    expect(fwd).to_be_enabled()
    p.locator('.shot').first.click()
    if mobile:
        screen=p.locator('#large')
        screen.evaluate('el=>el.decode()')
        bounds=screen.bounding_box()
        y=bounds['y']+bounds['height']/2
        p.mouse.move(bounds['x']+bounds['width']*.85,y)
        p.mouse.down()
        p.mouse.move(bounds['x']+bounds['width']*.2,y,steps=6)
        p.mouse.up()
        expect(p.locator('#counter')).to_have_text('2 / 12')
        p.locator('[data-step="-1"]').click()
    for i in range(12):
        expect(p.locator('#counter')).to_have_text(str(i+1)+' / 12')
        assert p.locator('#large').evaluate('async e=>{await e.decode();return e.naturalWidth>=780}')
        assert p.locator('#viewer').evaluate('d=>d.scrollWidth<=d.clientWidth+1 && d.scrollHeight<=d.clientHeight+1')
        if mobile:p.locator('[data-step="1"]').click()
        else:p.keyboard.press('ArrowRight')
    expect(p.locator('#counter')).to_have_text('1 / 12')
    p.keyboard.press('ArrowLeft')
    expect(p.locator('#counter')).to_have_text('12 / 12')
    p.keyboard.press('Escape')
    expect(p.locator('.shot').last).to_be_focused()
    if not mobile:
        for anchor in p.locator('nav a').all():
            fragment=anchor.get_attribute('href')
            anchor.click()
            assert p.url.endswith(fragment)
            assert abs(p.locator(fragment).bounding_box()['y']-42)<3 or fragment=='#faq'
    for item in p.locator('details').all():
        item.locator('summary').click()
        expect(item.locator('p').first).to_be_visible()
    assert p.locator('code').text_content()==apk_hash
    store_url = 'https://www.rustore.ru/catalog/app/app.mayak.transfer'
    for scope, label in (('.meta', 'Установить «Маяк» через RuStore'),
                         ('#faq', 'RuStore'), ('.resources', 'Открыть в RuStore')):
        link = p.locator(scope+' a[href="'+store_url+'"]')
        expect(link).to_be_visible()
        expect(link).to_have_accessible_name(label)
    expect(p.locator('#faq a[href$="/releases/tag/v2.1.0"]')).to_be_visible()
    assert p.evaluate('document.documentElement.scrollWidth <= innerWidth')
    with p.expect_popup() as page:
        p.locator('.guest').click()
    chat=page.value
    expect(chat.locator('#nav .tab')).to_have_count(4)
    if location.startswith('http'):
        assert chat.url.endswith('/chat/index.html')
        chat.evaluate('navigator.serviceWorker.ready.then(()=>true)')
        ctx.set_offline(True)
        chat.reload()
        expect(chat.locator('#nav .tab')).to_have_count(4)
    else:
        assert chat.url.endswith('/guest.html')
    assert not errors,errors[:5]
    assert all(urlparse(u).hostname in (None,'127.0.0.1') for u in network if u.startswith(('http:','https:')))
    ctx.close()
    print('PASS', 'mobile' if mobile else 'desktop',urlparse(location).scheme,'download, MP4, 12 shots, keyboard, FAQ, guest',flush=True)

server=ThreadingHTTPServer(('127.0.0.1',0),partial(Local,directory=str(site)))
Thread(target=server.serve_forever,daemon=True).start()
try:
    with sync_playwright() as pw:
        browser=pw.chromium.launch(headless=True,args=['--mute-audio'])
        run(browser,'http://127.0.0.1:'+str(server.server_port)+'/',False)
        run(browser,'http://127.0.0.1:'+str(server.server_port)+'/',True)
        browser.close()
finally:
    server.shutdown()
    server.server_close()
