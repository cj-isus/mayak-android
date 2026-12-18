"""Two browser guests with a virtual microphone cable. Never plays system audio.

The real production worklet, worker, WASM and chat scheduler run independently
in each browser context. Only the microphone source and speaker sink are
substituted. A transfer crosses contexts as 48 kHz PCM, never as text or keys.
"""
import base64
from pathlib import Path
import time
from playwright.sync_api import sync_playwright,expect
import sys

HOOK=r"""
(() => {
 const Native=AudioContext
 const test={out:[], received:0}
 window.radioLab=test
 const encode=buf=>{
   const a=new Uint8Array(buf);let s=''
   for(let p=0;p<a.length;p+=16384) s+=String.fromCharCode(...a.subarray(p,p+16384))
   return btoa(s)
 }
 window.AudioContext=class extends Native {
   constructor(options) {
     super(options)
     test.ctx=this
     test.mic=this.createMediaStreamDestination()
     test.mic.channelCount=1
   }
   createBufferSource(){
     const node=super.createBufferSource(), start=node.start.bind(node)
     node.start=(...args)=>{
       const pcm=Int16Array.from(node.buffer.getChannelData(0),x=>Math.round(x*32768))
       test.out.push({pcm:encode(pcm.buffer),at:performance.now()})
       start(...args)
     }
     return node
   }
 }
 navigator.mediaDevices.getUserMedia=async opts=>{
   if(opts.video) throw new DOMException('No test camera','NotAllowedError')
   return test.mic.stream
 }
 test.accept=raw=>{
   const bytes=Uint8Array.from(atob(raw),c=>c.charCodeAt(0))
   const data=Float32Array.from(new Int16Array(bytes.buffer),x=>x/32768)
   const buf=test.ctx.createBuffer(1,data.length,48000)
   buf.copyToChannel(data,0)
   const node=Native.prototype.createBufferSource.call(test.ctx)
   node.buffer=buf
   node.connect(test.mic)
   node.start()
   test.received++
 }
})()
"""
errors=[]
url=Path(__file__).resolve().parents[1].joinpath('dist/guest.html').as_uri()
def guest(b):
    ctx=b.new_context(viewport={'width':405,'height':845},reduced_motion='reduce')
    ctx.add_init_script(HOOK)
    page=ctx.new_page()
    page.set_default_timeout(12000)
    page.on('pageerror',lambda err:errors.append(str(err)))
    page.on('console',lambda msg:errors.append(msg.text) if msg.type=='error' else None)
    page.goto(url)
    return page

def click(p,name):
    p.locator('[data-action="'+name+'"]:visible').first.click()

def qr(p):
    click(p,'card')
    data=p.locator('#qr').screenshot()
    click(p,'dismiss')
    return data

def pair(p,data):
    click(p,'scan')
    with p.expect_file_chooser(timeout=5000) as fc:
        click(p,'import-qr')
    fc.value.set_files({'name':'test.png','mimeType':'image/png','buffer':data})
    expect(p.locator('.digits')).to_be_visible()
    return p.locator('.digits').inner_text()

def arm(page):
    click(page,'confirm')
    page.locator('#detail .dialog-head [data-action=radio]').click()
    expect(page.locator('#detail [data-state]')).to_have_text('Слушаем эфир',timeout=15000)

def send(a,b,text,drop=False):
    a.locator('#compose textarea').fill(text)
    start=time.monotonic()
    a.locator('#compose .send').click()
    expect(a.locator('#history .mine .body-text').last).to_have_text(text)
    log=[]
    end=start+27
    while time.monotonic()<end:
        for i,(p,q) in enumerate([(a,b),(b,a)]):
            event=p.evaluate('radioLab.out.shift()')
            if event:
                ms=len(base64.b64decode(event['pcm']))//96
                log.append([i,ms])
                if drop and len(log)==1:
                    continue
                q.evaluate('(s)=>radioLab.accept(s)',event['pcm'])
        if a.locator('#history .mine .delivery').last.text_content() in ('Доставлено','Прочитано'):
            break
        a.wait_for_timeout(25)
    elapsed=round((time.monotonic()-start)*1000)
    print('wall_ms',elapsed,'bursts: [sender 0 / receiver 1, duration ms]',log,flush=True)
    expect(a.locator('#history .mine .delivery').last).to_have_text('Доставлено',timeout=1000)
    expect(b.locator('.theirs .body-text').last).to_have_text(text,timeout=1000)
    assert log[-1][0]==1
    assert all(x[1] in (560,752,1120,1504,3764,5556) for x in log)
    if drop:
        assert log[0]==[0,752] and log[1]==[0,1504],log
    return log

with sync_playwright() as pw:
    browser=pw.chromium.launch(headless=True,args=['--mute-audio','--disable-background-timer-throttling',
        '--disable-renderer-backgrounding','--disable-backgrounding-occluded-windows'])
    a,b=guest(browser),guest(browser)
    try:
        card_a,card_b=qr(a),qr(b)
        assert pair(a,card_b)==pair(b,card_a)
        arm(a);arm(b)
        first=send(a,b,'На связи')
        if '--smoke' not in sys.argv:
            assert first==[[0,560],[1,560]],first
            send(b,a,'Уже рядом',True)
            send(a,b,'Длинное сообщение с кириллицей и эмодзи 🎧')
            assert a.locator('#history .message').count()==b.locator('#history .message').count()==3
        assert not errors,errors[:5]
        print('PASS: authenticated browser audio conversation via virtual PCM')
    except Exception:
        for p in (a,b):
            print(p.locator('body').inner_text()[-500:])
        print('errors',errors[:5])
        raise
    finally:
        browser.close()
