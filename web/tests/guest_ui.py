"""Browser acceptance via two independent guests. Playwright Chromium, no server or audio output."""
from pathlib import Path
import argparse
from playwright.sync_api import sync_playwright, expect

parser = argparse.ArgumentParser()
parser.add_argument('--shots', type=Path)
parser.add_argument('--url')
args=parser.parse_args()
if args.shots:
    args.shots.mkdir(exist_ok=True,parents=True)
base=Path(__file__).resolve().parents[1]
url=args.url or (base/'dist/guest.html').as_uri()
errors=[]

def screen(page, label):
    if args.shots:
        page.screenshot(path=str(args.shots/(label+'.png')), animations='disabled')
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'), label

def pick(p,action,where=''):
    q=(where+' ' if where else '')+'[data-action="'+action+'"]'
    p.locator(q).filter(visible=True).first.click()

def tab(p,name):
    p.locator('[data-action="tab"][data-id="'+name+'"]').click()

def name(p,value):
    pick(p,'name')
    p.locator('#name').fill(value)
    p.locator('#sheet-form button').click()
    expect(p.locator('#sheet')).not_to_be_visible()

def qr(p):
    expect(p.locator('#qr')).to_be_visible()
    return p.locator('#qr').screenshot(animations='disabled')

def scan(p,data,inside=False):
    if not inside:
        if p.locator('#detail .dialog-frame').count():
            pick(p,'contact')
            pick(p,'scan','#sheet')
        else:
            pick(p,'scan','#panel')
    with p.expect_file_chooser(timeout=5000) as fc:
        pick(p,'import-qr')
    fc.value.set_files({'name':'test.png','mimeType':'image/png','buffer':data})

def create(browser,w=390,h=840):
    ctx=browser.new_context(viewport={'width':w,'height':h},device_scale_factor=1,locale='ru-RU',
                            reduced_motion='reduce',is_mobile=w<600,has_touch=w<600)
    page=ctx.new_page()
    page.set_default_timeout(6000)
    page.on('pageerror',lambda err:errors.append(str(err)))
    page.on('console',lambda msg:errors.append(msg.text) if msg.type=='error' and 'favicon' not in msg.text else None)
    page.goto(url)
    expect(page.locator('#nav .tab')).to_have_count(4)
    return page

with sync_playwright() as pw:
    browser=pw.chromium.launch(headless=True,args=['--mute-audio'])
    a=create(browser)
    b=create(browser,430,900)
    try:
        screen(a,'01-welcome')
        name(a,'Иван')
        name(b,'Вячеслав')
        pick(a,'card')
        screen(a,'02-qr')
        invite_a=qr(a)
        pick(a,'dismiss')
        pick(b,'card')
        invite_b=qr(b)
        pick(b,'dismiss')
        scan(a,invite_b)
        scan(b,invite_a)
        expect(a.locator('.digits')).to_be_visible()
        expect(b.locator('.digits')).to_be_visible()
        assert a.locator('.digits').inner_text()==b.locator('.digits').inner_text()
        screen(a,'03-key')
        for p in (a,b):
            pick(p,'confirm')
            expect(p.locator('#compose textarea')).to_be_visible()
        screen(a,'04-empty')
        box=a.locator('#compose textarea')
        box.fill('Встречаемся в 19:30')
        expect(a.locator('#estimate')).to_contain_text('0,75 с')
        pick(a,'attach')
        screen(a,'05-attach')
        pick(a,'send-qr')
        sealed=qr(a)
        scan(b,sealed)
        pick(b,'ack-qr')
        reply=qr(b)
        pick(b,'dismiss')
        pick(a,'scan','#sheet')
        scan(a,reply,inside=True)
        expect(a.locator('.delivery')).to_have_text('Доставлено')
        screen(a,'06-delivered')
        expect(b.locator('#history .body-text')).to_have_text('Встречаемся в 19:30')
        pick(b,'message')
        pick(b,'reply')
        b.locator('#compose textarea').fill('Да, у входа 👋')
        pick(b,'attach');pick(b,'send-qr')
        scan(a,qr(b))
        pick(a,'dismiss')
        expect(a.locator('.quote')).to_have_text('Встречаемся в 19:30')
        box.fill('Дойду за 5 минут')
        screen(a,'07-chat')
        pick(a,'message')
        screen(a,'08-message')
        pick(a,'dismiss')
        pick(a,'back')
        screen(a,'09-threads')
        a.reload()
        expect(a.locator('.thread')).to_have_count(1)
        pick(a,'open')
        expect(a.locator('#history .message')).to_have_count(2)
        pick(a,'back')
        for name in ['near','air','settings']:
            tab(a,name)
            screen(a,'10-'+name)
        pick(a,'modes')
        screen(a,'11-modes')
        a.locator('[data-action="mode"][data-id="audible"]').click()
        expect(a.locator('[data-action="audible-ok"]')).to_be_visible()
        pick(a,'dismiss')
        pick(a,'theme')
        a.locator('[data-action="set-theme"][data-id="light"]').click()
        expect(a.locator('html')).to_have_attribute('data-light','true')
        tab(a,'chats');pick(a,'open')
        screen(a,'12-light')
        a.set_viewport_size({'width':1240,'height':800})
        expect(a.locator('#side')).to_be_visible()
        screen(a,'13-desktop')
        a.set_viewport_size({'width':320,'height':510})
        screen(a,'14-small')
        assert not errors,errors[:6]
        print('PASS two isolated guests: two QR cards, matching code, encrypted text, QR return, reply, history, consent, responsive views')
    except Exception:
        for i,p in enumerate((a,b)):
            print('PAGE',i,p.locator('body').inner_text()[-650:])
            screen(p,'failed-'+str(i))
        print('ERRORS',errors[:8])
        raise
    finally:
        browser.close()
