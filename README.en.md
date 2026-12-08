# LyricBridge

**Русская версия:** [README.md](README.md)

Shows **synced song lyrics on the lockscreen of devices running ColorOS 16/17** for any Android music player — Tidal, Spotify, Yandex Music, VK, Deezer, local players and everything else. No root required.

Developed and tested on **OPPO Find X7 Ultra (PHY110)**, ColorOS 17 (Android 17), kernel 6.1.157.

Author: **[@shadow1_bonnie](https://t.me/shadow1_bonnie)**

---

## How it works

ColorOS has a built-in "lyrics on lockscreen" layer, but it only turns on for packages from the SystemUI whitelist, and only if the app itself publishes LRC inside its `MediaSession` metadata.

LyricBridge gets around this:

1. **Reads the active `MediaSession`** of any player through `NotificationListenerService` — the system exposes title, artist, duration, artwork and playback position.
2. **Finds the lyrics** in the open [lrclib.net](https://lrclib.net) database, or takes them straight from the player's metadata when the player publishes LRC (`ucar.media.metadata.LYRICS_WHOLE`, `lyricInfo` — that is what QQ Music, Kugou and NetEase do).
3. **Publishes its own proxy `MediaSession`** carrying the `lyricInfo` key (a JSON with `songName`, `artist`, `lyric`, `songId` and friends) — this is exactly what `LyricParser` inside SystemUI reads.
4. **Masquerades as a whitelisted package** (`com.netease.cloudmusic`); otherwise ColorOS never enables the lyric layer.
5. Transport controls — play/pause/next/prev/seek — are **forwarded to the real player**.

### Key technical notes

| Component | Role |
|---|---|
| `MediaListener` | `NotificationListenerService`: watches sessions, fetches lyrics, publishes the proxy session and the notification |
| `Lrc` | timestamped `.lrc` parser |
| `LyricsApi` | lrclib client: exact lookup → field search → title search, with title and duration verification |
| `MainActivity` | status, permissions, service rebind, Telegram button |

Things discovered the hard way:

- Metadata must be published **on lyric-line change**, but not more often — otherwise SystemUI restarts the animation and the text flickers.
- Playback position inside `PlaybackState` must not be pushed too often — the card redraws and the lyric panel disappears.
- `speed` must be `0` when paused, otherwise the system drifts ahead in time.
- On track change the accumulated LRC and artwork must be reset, otherwise the previous song's text or cover is shown.
- A placeholder line at `[00:00.00]` cannot replace missing lyrics: ColorOS renders the panel only for real lyric lines.

---

## Installation

1. Install the APK from [Releases](../../releases) (or build it yourself).
2. Open the app and grant **notification access** (Settings → Notifications → Notification access → LyricBridge).
3. Allow **notifications**.
4. Play a track in any player and lock the screen.

If the lyrics do not appear, press **"Перепривязать службу"** (Rebind service). ColorOS does not rebind the listener by itself after a reinstall or reboot; the button either brings the service up or opens the right settings screen.

---

## Building

The project builds **without Gradle**, using Android SDK tools directly.

Requirements: Android SDK (build-tools 35, platform android-35), JDK.

```powershell
# build and install to a connected device
powershell -ExecutionPolicy Bypass -File .\build_one.ps1

# build only (produces LyricBridge.apk)
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

`build.ps1` runs: `aapt2 compile` → `aapt2 link` → `javac` → `d8` → pack `classes.dex` → `zipalign` → `apksigner`.

A debug keystore is generated before signing (`debug.keystore`); it is not committed to the repository.

---

## Project layout

```
AndroidManifest.xml
src/com/lyricbridge/app/
  MainActivity.java     UI, permissions, service rebind
  MediaListener.java    core: sessions, lyrics, proxy session, notification
  LyricsApi.java        lrclib + JSON parsing
  Lrc.java              LRC parser
res/values/strings.xml
res/drawable/           icons
build.ps1               build APK
build_one.ps1           build + install to device
make_icons.py           icon generation
test/                   lyrics matching unit test
```

---

## Limitations

- Works **only on ColorOS/OPPO** (it relies on its package whitelist and metadata keys).
- The package masquerade is a forced workaround: without root the lyric layer is not enabled for third-party packages.
- For tracks with an instrumental intro the panel appears at the first real lyric line; the shell does not render placeholders.
- Lyrics are matched by title and artist; rare editions and remixes may not be found.
- Lyrics are cached locally, so previously played tracks open instantly and offline.

---

## Disclaimer

The project does not modify players and does not bypass their protection: it reads public `MediaSession` metadata and renders lyrics in its own session. Use it on your own device.

---

Made by **[@shadow1_bonnie](https://t.me/shadow1_bonnie)** · LyricBridge v0.4 Beta
