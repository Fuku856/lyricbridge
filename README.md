# LyricBridge

**Русская версия:** [README.ru.md](README.ru.md) · **日本語:** [README.ja.md](README.ja.md)

Shows **synced song lyrics on the lockscreen of devices running ColorOS 16/17** for any Android music player — Tidal, Spotify, Yandex Music, VK, Deezer, local players and everything else. No root required.

Developed and tested on **OPPO Find X7 Ultra (PHY110)**, ColorOS 17 (Android 17), kernel 6.1.157.

Author: **[ShadowBonn21](https://github.com/ShadowBonn21/lyricbridge)** · Fork by **Fuku856**

### What this fork adds

- New Material 3 (Jetpack Compose) interface with Material You colors and dark theme.
- Setup checklist with live status: notification access, notifications, service connection, battery and ColorOS auto-launch.
- Manual lyrics search, "no lyrics for this song", and per-song / global timing adjustment.
- Lyrics sources you can reorder and switch: your own `.lrc` files in a folder (UTF-8 or Shift_JIS) and lrclib.net.
- Settings for which players get lyrics, storage management, localized notification (English, Japanese, Russian — follows the system / per-app language).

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
| `ServiceGuard` | reconnects the listener after a drop, a reboot or an update, and checks it every 30 minutes |
| `Lrc` | timestamped `.lrc` parser |
| `LyricsApi` | lrclib client: exact lookup → field search → title search, with title and duration verification |
| `LyricsRepository` | lookup order: your choice → enabled sources in your order (`LocalLrcProvider`, `LrclibProvider`); lrclib results are cached |
| `LyricsStore` | lyrics cache and manual choices on disk |
| `MainActivity` + `ui/` | Compose screens: setup, now playing, search, settings, about |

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

The home screen shows a checklist of what is still missing. The app reconnects the service by itself when the system drops it (Android 14+). If it still shows as not connected, press **Reconnect**; if that fails, the app tells you which switch to toggle. When and why the app was last stopped is shown under **Settings → Advanced**.

If the lyrics are wrong or missing, use **Search lyrics** on the home screen (or in the notification). If they are early or late, use **Timing**.

---

## Building

Requirements: Android SDK (platform 37), JDK 17+ (the one bundled with Android Studio works).

```powershell
# build (app/build/outputs/apk/debug/app-debug.apk)
.\gradlew.bat assembleDebug

# build and install to a connected device
.\gradlew.bat installDebug

# unit tests
.\gradlew.bat testDebugUnitTest
```

The APK is signed with the local debug key, which differs from the upstream releases: uninstall the upstream app before installing this fork.

---

## Project layout

```
app/src/main/
  AndroidManifest.xml
  java/com/lyricbridge/app/
    MainActivity.kt        Compose host
    ui/                    screens (Home, Search, Settings, About) and theme
    LyricBridgeState.kt    state shared between the service and the screens
    Prefs.kt               settings
    MediaListener.java     core: sessions, lyrics, proxy session, notification
    ServiceGuard.java      keeps the listener connected
    LyricsRepository.java  lookup order
    LyricsStore.java       cache and manual choices
    LocalLrcProvider.java  .lrc files from a chosen folder
    LrclibProvider.java    lrclib.net
    LyricsApi.java         lrclib client + JSON parsing
    Lrc.java               LRC parser and time shift
  res/                     strings (en, ja, ru), icons
app/src/test/              unit tests
make_icons.py              icon generation
```

---

## Limitations

- Works **only on ColorOS** (it relies on its package whitelist and metadata keys).
- The package masquerade is a forced workaround: without root the lyric layer is not enabled for third-party packages.
- For tracks with an instrumental intro the panel appears at the first real lyric line; the shell does not render placeholders.
- Lyrics are matched by title and artist; rare editions and remixes may not be found.
- Lyrics are cached locally, so previously played tracks open instantly and offline.

---

## Disclaimer

The project does not modify players and does not bypass their protection: it reads public `MediaSession` metadata and renders lyrics in its own session. Use it on your own device.

---

Made by **[ShadowBonn21](https://github.com/ShadowBonn21/lyricbridge)** · fork by **Fuku856** · LyricBridge 0.6.0-fork · GPLv3
