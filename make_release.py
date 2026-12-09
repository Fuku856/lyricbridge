import json
import os
import urllib.request

TOKEN = os.environ["GH_TOKEN"]
REPO = "ShadowBonn21/lyricbridge"
TAG = "v0.5"

RU = """Релиз с исправлением накопившихся багов.

**Исправлено**
- если текст не найден — больше не показываются строки предыдущего трека;
- пауза и снятие с паузы работают с локскрина на любом треке;
- таймлайн больше не продолжается от прошлой песни;
- подбор текста строгий: название + исполнитель + длительность (раньше подставлялись слова одноимённых песен других исполнителей);
- панель текста появляется с самого начала песни, а не только с началом вокала;
- перемотка ползунком корректно переносит строку текста;
- перезапуск трека кнопкой «предыдущий» сбрасывает текст и прогресс;
- быстрое переключение назад-вперёд-назад больше не ломает панель текста;
- кэш текстов переведён на v5 — старые неверные подборки не всплывают.

**Интерфейс**
- выбор языка RU/EN (запоминается);
- кнопка GitHub;
- кнопка «Перепривязать службу» — поднимает слушатель, если ColorOS его не привязал после обновления или перезагрузки.

**Установка**
1. Установить APK.
2. Выдать доступ к уведомлениям и разрешение на уведомления.
3. Включить трек и заблокировать экран.

Сделано [@shadow1_bonnie](https://t.me/shadow1_bonnie)
"""

EN = """## English

Release with accumulated bug fixes.

**Fixed**
- when no lyrics are found, the previous track's lines are no longer shown;
- pause and resume work from the lockscreen on any track;
- the timeline no longer continues from the previous song;
- strict lyrics matching: title + artist + duration (previously same-name songs by other artists were substituted);
- the lyric panel appears from the very start of the song, not only when the vocals begin;
- seeking with the slider moves the lyric line correctly;
- restarting a track with the previous button resets the lyrics and progress;
- rapid prev/next/prev switching no longer breaks the lyric panel;
- lyrics cache bumped to v5 so old wrong matches never resurface.

**UI**
- RU/EN language switch (persisted);
- GitHub button;
- Rebind service button — brings the listener up when ColorOS fails to bind it after an update or reboot.

**Install**
1. Install the APK.
2. Grant notification access and notification permission.
3. Play a track and lock the screen.

Made by [@shadow1_bonnie](https://t.me/shadow1_bonnie)
"""

body = RU + "\n---\n\n" + EN

payload = json.dumps({
    "tag_name": TAG,
    "name": "LyricBridge v0.5 Beta",
    "body": body,
    "draft": False,
    "prerelease": True,
}).encode("utf-8")

req = urllib.request.Request(
    f"https://api.github.com/repos/{REPO}/releases",
    data=payload,
    method="POST",
    headers={
        "Authorization": "token " + TOKEN,
        "User-Agent": "dsh",
        "Accept": "application/vnd.github+json",
        "Content-Type": "application/json; charset=utf-8",
    },
)
rel = json.loads(urllib.request.urlopen(req, timeout=60).read())
print("release:", rel["tag_name"], rel["id"])

with open("LyricBridge.apk", "rb") as fh:
    data = fh.read()

up = urllib.request.Request(
    f"https://uploads.github.com/repos/{REPO}/releases/{rel['id']}/assets?name=LyricBridge-v0.5.apk",
    data=data,
    method="POST",
    headers={
        "Authorization": "token " + TOKEN,
        "User-Agent": "dsh",
        "Content-Type": "application/vnd.android.package-archive",
    },
)
asset = json.loads(urllib.request.urlopen(up, timeout=120).read())
print("asset:", asset["name"], asset["size"], "bytes")
print(asset["browser_download_url"])
