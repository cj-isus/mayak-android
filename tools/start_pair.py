"""Interactive local ADB runner. Never chooses an emulator or changes media volume."""
import argparse
import csv
import json
from pathlib import Path
import shutil
import subprocess
import time
from mayak2_pair import pair_run

HERE=Path(__file__).resolve().parent


def read(*cmd):
    return subprocess.run(['adb',*cmd],text=True,encoding='utf8',errors='replace',
                          capture_output=True,timeout=12,check=True).stdout.strip()


def phones():
    physical=[]
    for row in read('devices').splitlines()[1:]:
        cols=row.split()
        if len(cols)<2 or cols[1]!='device' or cols[0].startswith('emulator-'):
            continue
        serial=cols[0]
        if read('-s',serial,'shell','getprop','ro.kernel.qemu')=='1':
            continue
        brand=read('-s',serial,'shell','getprop','ro.product.brand')
        model=read('-s',serial,'shell','getprop','ro.product.model')
        physical.append((serial,brand,model))
    physical.sort(key=lambda item:0 if 'honor' in item[1].lower() else 1)
    return physical


def csv_report(path):
    data=json.loads(path.read_text(encoding='utf8'))
    fields={'from':'Откуда','profile':'Профиль','actual':'Принят профиль',
            'exact':'Точно получено','acked':'Ответ проверен','duplicate':'Повтор',
            'size':'Размер кадра','parts':'Пакетов','transmissions':'Отправлено частей',
            'to_open_ms_est':'Приём, мс (оценка)','clock_uncertainty_ms_est':'Погрешность часов, мс (оценка)',
            'to_ack_ms':'До ответа, мс','quality':'Совпадение бит, %','offset_hz':'Сдвиг, Гц',
            'combined':'Объединены повторы','tx_volume':'Громкость отправителя','rx_volume':'Громкость получателя'}
    with path.with_suffix('.csv').open('w',newline='',encoding='utf-8-sig') as file:
        writer=csv.writer(file,delimiter=';')
        writer.writerow(fields.values())
        for row in data['cases']:
            writer.writerow([row.get(k) for k in fields])


def start():
    print('Маяк 2.0  ·  Проверка двух Android-телефонов\n')
    if not shutil.which('adb'):
        raise RuntimeError('Добавьте Android Platform Tools в PATH и повторите запуск.')
    items=phones()
    if len(items)!=2:
        raise RuntimeError('Нужно ровно два физических телефона в состоянии device. Сейчас доступно '+str(len(items))+'.')
    for role,(_,brand,model) in zip('AB',items):
        print(role,brand,model)
    print('\nУстановятся отдельные тестовые APK «Маяк 2.0». Для микрофона будет выдано разрешение.')
    print('Будут открыты два временных профиля. Звонки и другие приложения со звуком закройте.')
    print('Отключите наушники, выберите комфортную громкость мультимедиа, разблокируйте телефоны.')
    print('Начните с 15–30 см. Динамик и микрофон должны оставаться открытыми.')
    print('Для остановки нажмите Ctrl+C. Системная громкость останется прежней.\n')
    print('1  Быстро — авто, по одному короткому сообщению в каждую сторону')
    print('2  Сравнение — четыре тихих профиля и авто, 10 коротких сообщений')
    print('3  Серия — 20 коротких, 10 обычных и 2 длинных сообщения')
    choice=input('Режим [1/2/3, пусто для выхода]  ').strip()
    if choice not in ('1','2','3'):
        return
    conditions=input('Запишите фактическое расстояние и положение телефонов  ').strip()
    if not conditions:
        return
    folder=HERE if (HERE/'mayak-2.apk').is_file() else HERE.parent
    if not all((folder/name).is_file() for name in ['mayak-2.apk','mayak-2-tests.apk']):
        raise RuntimeError('Положите оба APK из архива рядом с программой запуска.')
    path=folder/'results'/('mayak2-'+time.strftime('%Y%m%d-%H%M%S')+'.json')
    options=argparse.Namespace(a=items[0][0],b=items[1][0],conditions=conditions,
        profiles='auto' if choice=='1' else 'auto,fast,balanced,steady,upper',
        repeat=3 if choice=='3' else 1, long=choice=='3',one_way=False,virtual=False,
        adb='adb',prepare=folder,out=path)
    try:
        pair_run(options)
    except SystemExit as exc:
        if exc.code!=2:
            raise
        print('Серия завершена с пропусками. Они включены в результат.')
    finally:
        if path.exists():
            data=json.loads(path.read_text(encoding='utf8'))
            if data['completed']:
                total=data['summary']['all']
                print('Получено точно',total['exact'],'из',len(data['cases']))
                print('С подтверждением',total['with_ack'],'из',total['total'])
                for size,numbers in data['summary'].get('sizes',{}).items():
                    name={'compact':'Короткие','full':'Обычные','multi':'Длинные'}[size]
                    print(name, numbers['with_ack'],'из',numbers['total'],
                          '· медиана до подтверждения, мс',numbers['ack_median_ms'] or '—')
                hearing=input('Что вы слышали у телефонов? Оставьте пустым, если не проверяли  ').strip()
                if hearing:
                    data['hearing']=hearing
                    path.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf8')
            csv_report(path)
            print('Данные проверки',path)
            print('Таблица',path.with_suffix('.csv'))


if __name__=='__main__':
    try:
        start()
    except KeyboardInterrupt:
        print('\nОстановлено.')
    except (OSError,ValueError,RuntimeError,subprocess.SubprocessError) as err:
        print('\nПроверка прервана.',err)
        raise SystemExit(1)
