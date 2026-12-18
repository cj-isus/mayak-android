"""Coordinate two real devices running Mayak 2, using only local ADB.

The text contains a random six-character challenge created by the sending
phone after the barrier. A receiver must report the same digest, and the sender
must obtain an authenticated ACK. Never changes media volume or unmutes.
"""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import secrets
import statistics
import subprocess
import time

PACKAGE = 'app.mayak.transfer.v2'
TEST = PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'
CLASS = 'app.mayak.transfer.AirPairDeviceTest'
QUIET = ('fast', 'balanced', 'steady', 'upper')
MODES = QUIET + ('auto', 'range')
ROOT = Path(__file__).resolve().parents[1]
BODIES = ('У входа', 'Жду ответ', '9:30', 'Еду', 'Ок', 'В пути')


def cases(presets, repeat, both, long):
    if not presets or any(mode not in MODES for mode in presets):
        raise ValueError('Choose a quiet profile')
    if not 1 <= repeat <= 10:
        raise ValueError('Use 1–10 repeats')
    out = []
    for i in range(repeat):
        for mode in presets:
            for role in ('AB' if both else 'A'):
                timeout = {'fast': 12, 'balanced': 17, 'auto': 24, 'range': 52}.get(mode, 42)
                out.append({'mode': mode, 'from': role, 'timeout': timeout,
                            'size': 'compact' if i % 2 == 0 else 'full',
                            'body': '' if i % 2 == 0 else BODIES[(i // 2) % len(BODIES)]})
    if long:
        for role in ('AB' if both else 'A'):
            out.append({'mode': 'auto', 'from': role, 'timeout': 65,
                        'size': 'multi', 'body': 'Проверка длинного сообщения 👋'})
    if len(out) > 80:
        raise ValueError('Limit one run to 80 messages')
    return out


@dataclass
class Clock:
    offset: float
    error: float


def result(case, sender, receiver, clocks):
    a = case['from']
    b = 'B' if a == 'A' else 'A'
    if 'size' in case and (sender.get('size') != case['size'] or sender.get('attempts',0) < 1):
        raise RuntimeError('No matching frame transmitted. Check the QA APK version and audio output.')
    direct = receiver.get('count') == 1 and receiver.get('source') == 'sound'
    exact = bool(direct and sender.get('digest') and sender['digest'] == receiver.get('digest'))
    ack = sender['ack'] - sender['at'] if sender['ack'] and sender['at'] else None
    opened, uncertainty = None, None
    if exact and sender['at'] and clocks.get(a) and clocks.get(b):
        opened = round(receiver['at'] - sender['at'] - clocks[b].offset + clocks[a].offset)
        uncertainty = round(clocks[a].error + clocks[b].error + 2, 1)
        if opened < 0:
            opened = None
    if ack is not None and ack < 0:
        ack = None
    actual = receiver.get('mode', -1)
    if actual not in (-1, 0, 1, 2, 3):
        raise AssertionError('Unexpected audible profile')
    return {'from': a, 'profile': case['mode'], 'actual': QUIET[actual] if actual >= 0 else None,
            'exact': exact, 'acked': exact and ack is not None, 'duplicate': receiver.get('count', 0) > 1,
            'size': sender.get('size'), 'parts': sender.get('parts'), 'transmissions': sender.get('attempts'),
            'to_open_ms_est': opened, 'clock_uncertainty_ms_est': uncertainty, 'to_ack_ms': ack,
            'quality': receiver.get('quality'), 'offset_hz': receiver.get('offset'),
            'combined': receiver.get('combined', False), 'tx_volume': sender['volume'],
            'rx_volume': receiver['volume']}


def summary(rows):
    def stats(r):
        times = sorted(x['to_ack_ms'] for x in r if x['acked'])
        return {'total': len(r), 'exact': sum(x['exact'] for x in r),
                'with_ack': len(times), 'duplicate': sum(x['duplicate'] for x in r),
                'first_try': sum(x['acked'] and x['parts'] == x['transmissions'] for x in r),
                'ack_median_ms': statistics.median(times) if times else None,
                'ack_p95_ms': times[(95*len(times)+99)//100-1] if times else None}
    return {'all': stats(rows), 'profiles': {
        role+'-'+mode: stats([x for x in rows if x['from'] == role and x['profile'] == mode])
        for role, mode in sorted(set((x['from'], x['profile']) for x in rows))},
        'sizes': {size: stats([x for x in rows if x.get('size') == size])
                  for size in ('compact','full','multi') if any(x.get('size') == size for x in rows)}}


class Phone:
    def __init__(self, serial, run, adb='adb'):
        if not re.fullmatch(r'[A-Za-z0-9._:-]{1,128}', serial) or not re.fullmatch('[a-f0-9]{32}', run):
            raise ValueError('Invalid device or QA session')
        self.base = [adb, '-s', serial]
        self.path = 'cache/air2-'+run+'-'
        self.run = run
        self.proc = None

    def cmd(self, *args, timeout=15, check=True):
        p = subprocess.run(self.base+list(args), text=True, capture_output=True,
                           encoding='utf8', errors='replace', timeout=timeout)
        if check and p.returncode:
            raise RuntimeError((p.stderr or p.stdout)[-500:])
        return p.stdout.strip() if p.returncode == 0 else ''

    def is_idle(self):
        window = self.cmd('shell','dumpsys','window','windows',check=False)
        if re.search(r'(?:mCurrentFocus|mFocusedApp)=[^\n]*incallui',window,re.I):
            return False
        audio = self.cmd('shell','dumpsys','audio',check=False)
        for block in re.finditer(r'## Audio mode:[^\n]*(?:\n[^\n]*){1,7}',audio):
            if re.search(r'MODE_(?:IN_CALL|IN_COMMUNICATION|RINGTONE|CALL_SCREENING)',block.group()):
                return False
        return True

    def boot_id(self):
        # A USB and a wireless ADB entry can point to the same handset.
        # Compare transient boot IDs in memory only, never add them to the report.
        value=self.cmd('shell','cat','/proc/sys/kernel/random/boot_id',check=False)
        return value if re.fullmatch(r'[a-fA-F0-9-]{36}',value) else None

    def prepare(self, folder, virtual):
        if self.cmd('get-state') != 'device':
            raise RuntimeError('ADB must be authorized and online')
        qemu = self.cmd('shell', 'getprop', 'ro.kernel.qemu') == '1'
        if (qemu or self.base[-1].startswith('emulator-')) and not virtual:
            raise RuntimeError('Use two physical phones for an acoustic measurement')
        if not self.is_idle():
            raise RuntimeError('Audio is in use, please wait for the call to finish')
        model = self.cmd('shell', 'getprop', 'ro.product.model')
        if folder:
            for filename in ['mayak-2.apk', 'mayak-2-tests.apk']:
                apk = folder / filename
                if not apk.is_file():
                    raise FileNotFoundError(apk)
                if 'Success' not in self.cmd('install', '--user', '0', '-r', '-t', str(apk), timeout=120):
                    raise RuntimeError('Installation failed. Existing data was not removed.')
            self.cmd('shell', 'pm', 'grant', PACKAGE, 'android.permission.RECORD_AUDIO')
        self.cmd('shell','run-as',PACKAGE,'pwd')
        if TEST not in self.cmd('shell','pm','list','instrumentation'):
            raise RuntimeError('Install matching APKs with --prepare DIR')
        self.cmd('shell','am','start','-W','-n',PACKAGE+'/app.mayak.transfer.MainActivity',timeout=40)
        return model

    def clock(self):
        samples = []
        for _ in range(7):
            begin = time.time_ns()/1e6
            raw = self.cmd('shell','date','+%s%3N',check=False)
            end = time.time_ns()/1e6
            if re.fullmatch('[0-9]{13}',raw):
                samples.append((end-begin, int(raw)-(begin+end)/2))
        if not samples:
            return None
        delay, diff = min(samples)
        return Clock(diff,delay/2)

    def start(self, role, script):
        encoded = base64.urlsafe_b64encode(json.dumps(script, ensure_ascii=False,
            separators=(',',':')).encode()).decode().rstrip('=')
        self.proc = subprocess.Popen(self.base+['shell','am','instrument','-w','-e','class',CLASS,
              '-e','qaRun',self.run,'-e','qaRole',role,'-e','qaCases',encoded,TEST],
              stdout=subprocess.PIPE, stderr=subprocess.STDOUT)

    def put(self, label, value='ok'):
        if not re.fullmatch('[A-Za-z0-9]+',label) or not re.fullmatch('[A-Za-z0-9._-]{1,256}',value):
            raise ValueError('Invalid barrier')
        # Both path and value have restricted alphabets. Atomic marker by rename.
        path=self.path+label
        self.cmd('shell', "run-as "+PACKAGE+" sh -c 'echo "+value+" > "+path+
                 ".tmp && mv "+path+".tmp "+path+"'")

    def get(self, label, seconds=100):
        end=time.monotonic()+seconds
        while time.monotonic() < end:
            item=self.cmd('shell','run-as',PACKAGE,'cat',self.path+label,check=False)
            if item:
                return item
            if self.proc.poll() is not None:
                raise RuntimeError('Phone left QA early. '+self.proc.communicate()[0].decode('utf8','replace')[-1000:])
            time.sleep(.16)
        raise TimeoutError(label)

    def finish(self):
        output=self.proc.communicate(timeout=40)[0].decode('utf8','replace')
        if self.proc.returncode or 'OK (1 test)' not in output:
            raise RuntimeError(output[-800:])

    def stop(self):
        if not self.proc or self.proc.poll() is not None:
            return
        try:
            self.put('stop')
            self.proc.communicate(timeout=15)
        except (RuntimeError, subprocess.SubprocessError):
            self.cmd('shell','am','force-stop',PACKAGE,check=False)
            self.proc.terminate()


def pair_run(args):
    if not args.a or not args.b or args.a == args.b:
        raise ValueError('Select two distinct devices')
    script = cases(args.profiles.split(','),args.repeat,not args.one_way,args.long)
    run = secrets.token_hex(16)
    devices={side:Phone(serial,run,args.adb) for side,serial in zip('AB',(args.a,args.b))}
    report={'started_utc': datetime.now(timezone.utc).isoformat(), 'conditions': args.conditions,
            'medium': 'virtual' if args.virtual else 'phones', 'hearing': 'not evaluated',
            'cases': [], 'completed': False}
    args.out.parent.mkdir(parents=True,exist_ok=True)
    if args.out.exists():
        raise FileExistsError('Select a new output file to preserve earlier measurements')
    def save():
        report['summary']=summary(report['cases'])
        args.out.write_text(json.dumps(report,indent=2,ensure_ascii=False),encoding='utf8')
    with ThreadPoolExecutor(max_workers=2) as pool:
        def both(f):
            futures={k:pool.submit(f,k,p) for k,p in devices.items()}
            return {k:t.result() for k,t in futures.items()}
        try:
            boots=both(lambda _,p:p.boot_id())
            if boots['A'] and boots['A']==boots['B']:
                raise ValueError('Two ADB endpoints refer to the same phone')
            report['phones']=both(lambda _,p:p.prepare(args.prepare,args.virtual))
            if not args.virtual and any(p.base[-1].startswith('emulator-') for p in devices.values()):
                raise ValueError('Use two physical phones')
            clocks=both(lambda _,p:p.clock())
            print(report['phones'],len(script),'messages',flush=True)
            if not all(both(lambda _,p:p.is_idle()).values()):
                raise RuntimeError('A phone is handling a call, the test was not started')
            both(lambda role,p:p.start(role,script))
            cards=both(lambda _,p:p.get('card'))
            both(lambda k,p:p.put('peer',cards['B' if k=='A' else 'A']))
            codes=both(lambda _,p:p.get('digits'))
            if codes['A']!=codes['B'] or not re.fullmatch('[0-9]{16}',codes['A']):
                raise RuntimeError('Safety numbers differ. The test stopped before transmission.')
            both(lambda _,p:p.put('trust'))
            for i,case in enumerate(script):
                label='t'+str(i)
                both(lambda _,p:p.get(label+'ready'))
                if i and i % 4 == 0:
                    clocks=both(lambda _,p:p.clock())
                src=case['from']
                dst='B' if src=='A' else 'A'
                devices[dst].put(label+'go')
                time.sleep(.35)
                devices[src].put(label+'go')
                tx=json.loads(devices[src].get(label+'result',case['timeout']+30))
                devices[dst].put(label+'finish')
                rx=json.loads(devices[dst].get(label+'result',30))
                row=result(case,tx,rx,clocks)
                report['cases'].append(row)
                print(i+1,src,row['profile'],row['size'],row['actual'],row['exact'],row['to_ack_ms'],flush=True)
                save()
                both(lambda _,p:p.put(label+'next'))
            both(lambda _,p:p.get('done'))
            both(lambda _,p:p.put('close'))
            both(lambda _,p:p.finish())
            report['completed']=True
        finally:
            both(lambda _,p:p.stop())
            save()
    print(json.dumps(report['summary'],ensure_ascii=False,indent=2))
    if report['summary']['all']['with_ack'] != len(script):
        raise SystemExit(2)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--a',required=True,help='First phone, sends first')
    parser.add_argument('--b',required=True,help='Second phone')
    parser.add_argument('--conditions',required=True,help='Measured separation and room description')
    parser.add_argument('--profiles',default='auto,fast,balanced,steady,upper')
    parser.add_argument('--repeat',type=int,default=1)
    parser.add_argument('--long',action='store_true',help='Also send Cyrillic text with emoji in both directions')
    parser.add_argument('--one-way',action='store_true',help='Only A sends text, B replies with ACKs')
    parser.add_argument('--out',type=Path,default=Path('mayak2-'+time.strftime('%Y%m%d-%H%M%S')+'.json'))
    parser.add_argument('--prepare',type=Path,help='Install the two QA APKs from this folder and grant microphone access')
    parser.add_argument('--adb',default='adb')
    parser.add_argument('--virtual',action='store_true',help='Test orchestration only. Always label results as virtual.')
    pair_run(parser.parse_args())


if __name__=='__main__':
    main()
