"""Assemble the public Pages site from the landing sources and the signed Android release."""
import base64
import hashlib
from pathlib import Path
import shutil
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
RELEASE_SHA = "d4e58449544a0e0dfad61d86d1cd46cb5cb1780b48c35f114dc2d0432f457b12"
FILM_SHA = "69e6f33eb252af2a62b621c2bbb9996ab9784ba490cbd9a432cfe95ef4344526"
GUEST_SHA = "bbc6e49fac0ca31de081dc3f3457c5a5e8143690003d21ac4843478b783cc340"


def check(data, expected, label):
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"Unexpected {label}")


def digest(text):
    return base64.b64encode(hashlib.sha256(text.encode()).digest()).decode()


def replace_once(text, before, after):
    if text.count(before) != 1:
        raise ValueError("Check the release template before publishing")
    return text.replace(before, after)


def write_text(path, text):
    path.write_bytes(text.encode("utf-8"))


def install_chat(app, guest):
    # The portable guest is also bundled in Android. Add offline caching only to /chat/.
    (app / "guest.html").write_bytes(guest)
    html = guest.decode("utf-8")
    script = html.split("<script>", 1)[1].split("</script>", 1)[0]
    online = script + "\nif('serviceWorker' in navigator)navigator.serviceWorker.register('./sw.js').catch(()=>{});"
    html = replace_once(html, script, online)
    html = replace_once(html, "sha256-" + digest(script), "sha256-" + digest(online))
    html = replace_once(html, "\n  \n  <style>", '\n  <link rel="manifest" href="./manifest.webmanifest">\n  <style>')
    write_text(app / "chat" / "index.html", html)
    worker = app / "chat" / "sw.js"
    write_text(worker, replace_once(worker.read_text("utf-8"), "__VERSION__", digest(html)[:16]))


def publish(apk, output):
    binary = apk.read_bytes()
    check(binary, RELEASE_SHA, "Android release")
    check((ROOT / "app" / "mayak.mp4").read_bytes(), FILM_SHA, "film")
    with ZipFile(apk) as archive:
        guest = archive.read("assets/messenger/index.html")
    check(guest, GUEST_SHA, "guest")
    output.mkdir()
    shutil.copyfile(ROOT / "index.html", output / "index.html")
    app = output / "app"
    shutil.copytree(ROOT / "app", app)
    install_chat(app, guest)
    # Retain old direct links, with an independent checksum for each filename.
    for name in ("Mayak-2.1.0-rustore.apk", "mayak-2.apk"):
        (app / name).write_bytes(binary)
        write_text(app / (name + ".sha256"), f"{RELEASE_SHA}  {name}\n")
    landing = app / "index.html"
    html = replace_once(landing.read_text("utf-8"), "__SUM__", RELEASE_SHA)
    size = f"{len(binary) / 1_000_000:.1f}".replace(".", ",")
    write_text(landing, replace_once(html, "__SIZE__", size))


if __name__ == "__main__":
    publish(Path(sys.argv[1]), Path(sys.argv[2]))
