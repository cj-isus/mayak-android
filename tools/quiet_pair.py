"""Install the isolated test build and run the offline modem suite or a two-phone exchange."""
import argparse
import concurrent.futures
import datetime
import json
import pathlib
import re
import subprocess
import sys
import time


PACKAGE = "app.mayak.transfer.quietqa"
METHOD = "app.mayak.transfer.ChatComposerDeviceTest#quietChatRoundTripThroughSpeakers"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
BENCH = "app.mayak.transfer.SoundLabDeviceTest#interferenceSweepIsDeterministicAndUsesTheSelectedBand"
STRESS = "app.mayak.transfer.SoundLabDeviceTest#measureLongDropouts"
RUNNER_ERRORS = r"INSTRUMENTATION_FAILED|Process crashed|INSTRUMENTATION_ABORTED"
ROLE_STATUS = {
    "ok": "код и отметка просмотра подтверждены",
    "request_missing": "запрос не появился в чате получателя",
    "echo_missing": "в чате нет ожидаемого ответа",
    "receipt_missing": "нет отметки о просмотре исходящего сообщения",
    "not_ready": "чат не готов к отправке",
    "not_started": "отправка не запускалась",
    "timeout": "ADB не дождался завершения проверки",
    "runner_error": "ошибка запуска или выполнения проверки",
}
REPEATABLE = {"ok", "request_missing", "echo_missing", "receipt_missing"}
CHANNEL_NAMES = {"CLEAN": "без помех", "NOISE": "шум 0 дБ", "ECHO": "эхо 28 мс", "GAP": "пропуск 40 мс"}


class RoleFailure(RuntimeError):
    def __init__(self, code):
        self.code = code
        super().__init__(ROLE_STATUS[code])


def adb(*args, timeout=60):
    p = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                       encoding="utf-8", errors="replace", timeout=timeout)
    if p.returncode:
        raise RuntimeError(p.stdout.strip())
    return p.stdout


def devices(digital=False, emulator=False):
    using_emulator = emulator is not False
    if using_emulator and not digital:
        raise RuntimeError("Эмулятор поддерживает только цифровую проверку.")
    ids = [row.split()[0] for row in adb("devices").splitlines()
           if re.match(r"^\S+\s+device$", row.strip())
           and row.startswith("emulator-") == using_emulator]
    if isinstance(emulator, str):
        if not re.fullmatch(r"emulator-[0-9]+", emulator) or emulator not in ids:
            raise RuntimeError("Указанный эмулятор недоступен. Проверьте его имя в adb devices.")
        return {"emulator": emulator}
    if using_emulator and len(ids) != 1:
        raise RuntimeError("Укажите один запущенный эмулятор после --emulator. Имена видны в adb devices.")
    if digital and len(ids) == 1:
        return {"emulator" if using_emulator else "android": ids[0]}
    if digital and len(ids) != 2:
        raise RuntimeError("Для цифрового теста подключите один Android или пару HONOR и realme.")
    if len(ids) != 2:
        raise RuntimeError("Нужны два подключённых и авторизованных устройства ADB.")
    models = [adb("-s", s, "shell", "getprop", "ro.product.brand").strip().lower() for s in ids]
    if sorted(models) != ["honor", "realme"]:
        raise RuntimeError("Ожидается пара HONOR и realme. Установка отменена.")
    return dict(zip(models, ids))


def run_role(serial, role):
    log = adb("-s", serial, "shell", "am", "instrument", "-w", "-e", "class", METHOD,
              "-e", "quiet_pair", role, RUNNER,
              timeout=290)
    check_result(log, role)


def check_result(log, role):
    if re.search(RUNNER_ERRORS, log):
        raise RoleFailure("runner_error")
    if re.search(r"(?m)^OK \(1 test\)\s*$", log) and "FAILURES!!!" not in log:
        return
    if role in ("origin", "echo"):
        for marker, code in (
            ("No quiet challenge on the receiving phone", "request_missing"),
            ("Missing matching echo", "echo_missing"),
            ("No read receipt for the exact outgoing message", "receipt_missing"),
            ("Chat is not ready", "not_ready"),
        ):
            if marker in log:
                raise RoleFailure(code)
        raise RoleFailure("runner_error")
    raise RuntimeError(role + "\n" + log[-1600:])


def role_status(job):
    """Keep ADB identifiers, chat contents and Java stacks out of saved reports."""
    try:
        job.result()
    except subprocess.TimeoutExpired:
        return "timeout"
    except RoleFailure as err:
        return err.code
    except (OSError, RuntimeError):
        return "runner_error"
    return "ok"


def speaker_round(pool, phones, first, second):
    started = time.monotonic()
    echo = pool.submit(run_role, phones[second], "echo")
    time.sleep(4)
    if echo.done() and echo.exception() is not None:
        origin_status, echo_status = "not_started", role_status(echo)
    else:
        origin = pool.submit(run_role, phones[first], "origin")
        # Both tests must release their activities and restore preferences before role reversal.
        origin_status, echo_status = role_status(origin), role_status(echo)
    passed = origin_status == echo_status == "ok"
    for label, code in ((first, origin_status), (second, echo_status)):
        print(f"  {label} · {ROLE_STATUS[code]}", flush=True)
    return {"origin": first, "responder": second, "passed": passed,
            "originStatus": origin_status, "responderStatus": echo_status,
            "runSeconds": round(time.monotonic() - started, 2)}


def speaker_series(phones, rounds, lead):
    results = []
    stopped = False
    first, second = lead, "honor" if lead == "realme" else "realme"
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        for i in range(rounds):
            print(f"{i+1}/{rounds}  {first} → {second} → {first}", flush=True)
            item = speaker_round(pool, phones, first, second)
            results.append(item)
            if item["passed"]:
                print("OK · код вернулся, оба просмотра подтверждены, дублей нет", flush=True)
            elif any(item[key] not in REPEATABLE for key in ("originStatus", "responderStatus")):
                stopped = True
                break
            first, second = second, first
    passed = sum(item["passed"] for item in results)
    save_report({"mode": "speakers", "requestedRounds": rounds, "passedRounds": passed, "runs": results})
    print(f"Успешных раундов {passed} из {len(results)}. Запланировано {rounds}.")
    if stopped:
        raise RuntimeError("Серия остановлена из-за ошибки запуска. Проверьте подключение и доступ к микрофону.")
    if passed != rounds:
        raise RuntimeError("Есть ошибки обмена. Результаты обоих телефонов сохранены в отчёте.")


def digital_rows(data, stress):
    """Only compare results with the same waveform and impairment settings."""
    invalid = "Неполный цифровой отчёт или другие параметры сигнала. Проверьте версии обоих APK."
    if (not isinstance(data, dict) or data.get("schema") != "mayak.sound.v1"
            or data.get("sampleRateHz") != 48000 or not isinstance(data.get("digital"), list)):
        raise RuntimeError(invalid)
    rows = data["digital"]
    expected = [400, 640, 800, 960, 1200] if stress else ["CLEAN", "NOISE", "ECHO", "GAP"]
    wanted = {(profile, high, channel) for profile, high in
              [("QUIET", False), ("ULTRA", False), ("ULTRA", True)]
              for channel in expected}
    for r in rows:
        if (not isinstance(r, dict) or type(r.get("highBand")) is not bool
                or not isinstance(r.get("profile"), str) or not isinstance(r.get("channel"), str)
                or r.get("levelPercent") != 18 or r.get("compact") is not True
                or r.get("payloadBytes") != 10 or r.get("samplesPerRun") != 276480
                or r.get("attempts") != 3 or type(r.get("exact")) is not int or not 0 <= r["exact"] <= 3
                or (stress and (r["channel"] != "GAP" or type(r.get("dropoutMs")) is not int))
                or (r["channel"] == "GAP" and not stress and r.get("dropoutMs") != 40)
                or (r["channel"] == "ECHO" and (r.get("echoDelayMs") != 28 or r.get("echoGain") != .55))
                or (r["channel"] == "NOISE" and r.get("snrDb") != 0)):
            raise RuntimeError(invalid)
        key = (r["profile"], r["highBand"], r["dropoutMs"] if stress else r["channel"])
        if key not in wanted:
            raise RuntimeError(invalid)
        wanted.remove(key)
    if wanted:
        raise RuntimeError(invalid)
    return rows


def bench(serial, stress=False):
    check_result(adb("-s", serial, "shell", "am", "instrument", "-w", "-e", "class", STRESS if stress else BENCH,
                     RUNNER, timeout=360), "digital")
    data = json.loads(adb("-s", serial, "exec-out", "run-as", PACKAGE, "cat", "files/sound-lab.json"))
    rows = digital_rows(data, stress)
    for row in reversed(rows):
        print(f'{condition(row):<29} · {row["exact"]}/{row["attempts"]}')
    print("Точных совпадений без повторов", sum(r["exact"] for r in rows), "из", sum(r["attempts"] for r in rows))
    return data


def condition(row):
    band = "18,00" if row["profile"] == "QUIET" else "22,13" if row["highBand"] else "20,63"
    label = f'пропуск {row["dropoutMs"]} мс' if row["channel"] == "GAP" else CHANNEL_NAMES[row["channel"]]
    return f'{band} кГц · {label}'


def summary(report):
    """Return counts keyed by actual settings, never relying on Android's newest-first order."""
    invalid = "Ожидается отчёт скрипта quiet_pair.py."
    if not isinstance(report, dict):
        raise RuntimeError(invalid)
    mode = report.get("mode")
    counts = {}
    if mode in ("digital", "digital-dropout"):
        devices = report.get("results")
        if not isinstance(devices, dict) or set(devices) not in ({"android"}, {"emulator"}, {"honor", "realme"}):
            raise RuntimeError(invalid)
        for device, data in devices.items():
            rows = digital_rows(data, mode == "digital-dropout")
            for row in reversed(rows):
                counts[device + " · " + condition(row)] = (row["exact"], row["attempts"])
    elif mode == "speakers":
        rows = report.get("runs")
        if not isinstance(rows, list) or not rows:
            raise RuntimeError(invalid)
        if report.get("requestedRounds", len(rows)) != len(rows):
            raise RuntimeError("В отчёте неполная серия. Проверьте результаты запуска ADB.")
        for row in rows:
            if (not isinstance(row, dict) or type(row.get("passed")) is not bool
                    or (row.get("origin"), row.get("responder")) not in (("honor", "realme"), ("realme", "honor"))):
                raise RuntimeError(invalid)
            if "responderStatus" in row or "originStatus" in row:
                status = (row.get("originStatus"), row.get("responderStatus"))
                if any(code not in REPEATABLE for code in status) or row["passed"] != (status == ("ok", "ok")):
                    raise RuntimeError("Ошибка запуска или несогласованный результат. Проверьте обе роли.")
            key = "Обмен начинает " + row["origin"]
            ok, n = counts.get(key, (0, 0))
            counts[key] = (ok + int(row["passed"]), n + 1)
    else:
        raise RuntimeError(invalid)
    return mode, counts


def compare(paths):
    if not paths:
        paths = sorted(pathlib.Path.cwd().glob("mayak-*.json"))[-2:]
    if len(paths) != 2 or paths[0].resolve() == paths[1].resolve():
        raise RuntimeError("Нужны два разных отчёта. Укажите --compare первый.json второй.json.")
    (mode, before), (new_mode, after) = [
        summary(json.loads(path.read_text(encoding="utf-8-sig"))) for path in paths]
    if mode != new_mode or before.keys() != after.keys():
        raise RuntimeError("Сравнивайте одинаковые режимы, устройства и направления обмена.")
    print(paths[0].name, "→", paths[1].name)
    print("Раунды с возвратом кода и двумя отметками" if mode == "speakers" else "Точные совпадения без повторов")
    for label, (n1, total1) in before.items():
        n2, total2 = after[label]
        print(f"{label} · {n1}/{total1} → {n2}/{total2}")
    print("Проверьте, что условия и устройства совпадают. Малые серии не доказывают преимущество режима.")


def save_report(report):
    name = datetime.datetime.now().strftime("mayak-%Y%m%d-%H%M%S-%f.json")
    with open(name, "x", encoding="utf-8") as file:
        json.dump(report, file, ensure_ascii=False, indent=2)
    print("Отчёт", name)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", type=pathlib.Path, default=pathlib.Path(__file__).resolve().parent)
    parser.add_argument("--check", action="store_true", help="check the pair without installing")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--compare", nargs="*", type=pathlib.Path,
                      help="compare two JSON reports offline, defaults to the two latest mayak-*.json files")
    mode.add_argument("--digital", action="store_true", help="test three bands digitally, no playback")
    mode.add_argument("--stress", action="store_true", help="digital dropouts from 400 to 1200 ms")
    parser.add_argument("--emulator", nargs="?", const=True, default=False, metavar="ID",
                        help="use an emulator for --digital or --stress, optionally by ID from adb devices")
    parser.add_argument("--rounds", type=int, choices=range(1, 6), default=2)
    parser.add_argument("--first", choices=("realme", "honor"), default="realme",
                        help="phone that initiates the first speaker exchange")
    args = parser.parse_args()
    if args.compare is not None:
        if args.check or args.emulator is not False:
            parser.error("--compare читает только локальные файлы")
        compare(args.compare)
        return
    if args.stress:
        args.digital = True
    if args.emulator is not False and not args.digital:
        parser.error("--emulator поддерживается только с --digital или --stress")
    phones = devices(args.digital, args.emulator)
    print(" + ".join(phones.keys()), flush=True)
    if args.check:
        return
    files = [args.dir / name for name in ("Mayak-Quiet.apk", "Mayak-Quiet-tests.apk")]
    if not all(p.is_file() for p in files):
        raise RuntimeError("Не найдены оба APK. Распакуйте комплект полностью.")
    missing_mic = False
    for serial in phones.values():
        for path in files:
            if "Success" not in adb("-s", serial, "install", "-r", "-t", str(path)):
                raise RuntimeError("Установка не подтверждена.")
        if not args.digital and "android.permission.RECORD_AUDIO: granted=true" not in adb(
                "-s", serial, "shell", "dumpsys", "package", PACKAGE):
            adb("-s", serial, "shell", "am", "start", "-n", PACKAGE + "/app.mayak.transfer.MainActivity")
            missing_mic = True
    if missing_mic:
        raise RuntimeError("Разрешите микрофон в «Маяк · Тихий» на обоих телефонах и повторите запуск.")
    if args.digital:
        results = {}
        for label, serial in phones.items():
            print("Цифровая проверка", label, flush=True)
            results[label] = bench(serial, args.stress)
        save_report({"mode": "digital-dropout" if args.stress else "digital", "results": results})
        return
    speaker_series(phones, args.rounds, args.first)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as exc:
        sys.exit("Ошибка проверки. " + str(exc))
