# LyricBridge

**Русская версия:** [README.ru.md](README.ru.md) · **日本語:** [README.ja.md](README.ja.md)

Shows **synced song lyrics on the lockscreen of devices running ColorOS 16/17** for any Android music player — Tidal, Spotify, Yandex Music, VK, Deezer, local players and everything else. No root required.

Developed and tested on **OPPO Find X7 Ultra (PHY110)**, ColorOS 17 (Android 17), kernel 6.1.157.

Author: **[ShadowBonn21](https://github.com/ShadowBonn21/lyricbridge)** · Fork by **Fuku856**

### What this fork adds

- New Material 3 (Jetpack Compose) interface with Material You colors and dark theme.
- Setup checklist with live status: notification access, notifications, service connection, battery and ColorOS auto-launch.
- Manual lyrics search, "no lyrics for this song", and per-song / global timing adjustment. For a song with no lyrics (not found, or turned off), the lock-screen lyrics panel only shows the song info, so it stays ready for the next song.
- Lyrics sources you can reorder and switch: your own `.lrc` files in a folder (UTF-8 or Shift_JIS), PetitLyrics, KuGou, LyricsPlus, Unison and lrclib.net. The added ones cover Japanese songs much better (see [Lyrics sources](#lyrics-sources)).
- Quick Settings tile to turn LyricBridge on and off. When off it stops looking up and showing lyrics (on Android 14+ the notification listener is unbound too). On Android 14+, opening Quick Settings also reconnects the service if the system dropped it, so lyrics come back without opening the app.
- Settings for which players get lyrics, what tapping the media notification opens (Lyric Bridge or the playing app), storage management, localized notification (English, Japanese, Russian — follows the system / per-app language).

---

## How it works

ColorOS has a built-in "lyrics on lockscreen" layer, but it only turns on for packages from the SystemUI whitelist, and only if the app itself publishes LRC inside its `MediaSession` metadata.

LyricBridge gets around this:

1. **Reads the active `MediaSession`** of any player through `NotificationListenerService` — the system exposes title, artist, duration, artwork and playback position.
2. **Finds the lyrics** in the enabled [lyrics sources](#lyrics-sources), or takes them straight from the player's metadata when the player publishes LRC (`ucar.media.metadata.LYRICS_WHOLE`, `lyricInfo` — that is what QQ Music, Kugou and NetEase do).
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
| `LyricsRepository` | lookup order: your choice → cache → enabled sources in your order; network sources are asked at the same time |
| `PetitLyricsProvider`, `KugouProvider`, `LyricsPlusProvider`, `UnisonProvider` | the added sources, each searching in the way that works best for it |
| `Match` | checks that a result is the same song: title, artist (also under another spelling, e.g. Spitz / スピッツ) and length |
| `XmlLyrics` | turns word-synced lyrics (PetitLyrics XML, TTML) into line-synced LRC |
| `LyricsStore` | lyrics cache and manual choices on disk |
| `MainActivity` + `ui/` | Compose screens: setup, now playing, search, settings |

Things discovered the hard way:

- Metadata must be published **on lyric-line change**, but not more often — otherwise SystemUI restarts the animation and the text flickers.
- Playback position inside `PlaybackState` must not be pushed too often — the card redraws and the lyric panel disappears.
- `speed` must be `0` when paused, otherwise the system drifts ahead in time.
- On track change the accumulated LRC and artwork must be reset, otherwise the previous song's text or cover is shown.
- A placeholder line at `[00:00.00]` cannot replace missing lyrics: ColorOS renders the panel only for real lyric lines.

---

## Lyrics sources

| Source | What it is | Notes |
|---|---|---|
| Your `.lrc` files | a folder you pick | read every time, never cached |
| [PetitLyrics](https://petitlyrics.com) | licensed Japanese synced lyrics (SyncPower) | needs a client ID at build time ([see below](#petitlyrics)); skipped without it |
| KuGou | large Chinese music service, strong on J-pop, anime and Vocaloid | unofficial API; "title - artist" headers and "作词：" credit lines are removed |
| [LyricsPlus](https://github.com/ibratabian17/lyricsplus) | combines Apple Music, QQ Music, Musixmatch and others | community-run mirrors, tried in turn |
| [Unison](https://unison.betterlyrics.org) | community lyrics database by Better Lyrics | its license requires the credit "Lyrics from Unison · submitted by …", shown as the last lyric line and as links in the app |
| [lrclib.net](https://lrclib.net) | open community database | |

- The default order is the list above; you can change it and switch sources off under **Settings → Lyrics sources**.
- All network sources are asked at the same time, and the result of the highest one in your order is used.
- Every result is checked against the title, artist and length, so lyrics of a different song are not shown.
- Found lyrics are cached. A song that no source has is remembered for a few days, and looked up again when you turn on another source.

On 33 popular Japanese songs, KuGou found 33, PetitLyrics 31, lrclib 30, LyricsPlus 28 and Unison 5.

---

## Installation

1. Install the APK from [Releases](../../releases) (or build it yourself).
2. Open the app and grant **notification access** (Settings → Notifications → Notification access → LyricBridge).
3. Allow **notifications**.
4. Play a track in any player and lock the screen.

The home screen shows a checklist of what is still missing. The app reconnects the service by itself when the system drops it (Android 14+). If it still shows as not connected, press **Reconnect**; if that fails, the app tells you which switch to toggle. When and why the app was last stopped is shown under **Settings → Advanced**.

If you don't open the app for a while, the system rarely lets it run in the background, so it may not notice that the service was dropped. Add the **LyricBridge** tile to Quick Settings (**Settings → General → Add**, or the Quick Settings edit screen): on Android 14+ just pulling down Quick Settings before you play reconnects it, and the tile shows whether it is connected.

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

### PetitLyrics

PetitLyrics needs a client ID, which is not in the source code. Without it the app builds normally and shows PetitLyrics as not configured.

- Locally, add it to `local.properties`: `petit.clientAppId=...`
- In CI, set the `PETIT_CLIENT_APP_ID` environment variable. The release workflow takes it from the repository secret of the same name.

It may only contain letters, digits, `_`, `.` and `-`; anything else stops the build.

If PetitLyrics rejects the ID (for example because it is no longer valid), the app stops asking it for that song, treats it as an error (so the song is looked up again later), and **Settings → Lyrics sources** shows "PetitLyrics rejected the client ID" with the error code.

---

## Project layout

```
app/src/main/
  AndroidManifest.xml
  java/com/lyricbridge/app/
    MainActivity.kt        Compose host
    ui/                    screens (Home, Search, Settings) and theme
    LyricBridgeState.kt    state shared between the service and the screens
    Prefs.kt               settings
    MediaListener.java     core: sessions, lyrics, proxy session, notification
    ServiceGuard.java      keeps the listener connected, turns LyricBridge on and off
    LyricsTileService.kt   Quick Settings tile
    LyricsRepository.java  lookup order
    LyricsStore.java       cache and manual choices
    LocalLrcProvider.java  .lrc files from a chosen folder
    LrclibProvider.java    lrclib.net
    LyricsApi.java         lrclib client + JSON parsing
    PetitLyricsProvider.java, KugouProvider.java, LyricsPlusProvider.java, UnisonProvider.java
                           the added sources
    Match.java             same-song check (title, artist, length)
    XmlLyrics.java         word-synced XML / TTML → LRC
    Net.java, Json.java    HTTP and JSON for the added sources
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
- KuGou and LyricsPlus are unofficial APIs and may change or stop working.
- Lyrics are cached locally, so previously played tracks open instantly and offline.

---

## Credits

- PetitLyrics lookup and song matching are based on [MusicBeatSP](https://github.com/Kdroidwin/MusicBeatSP) (GPLv3).
- Lyrics come from PetitLyrics, KuGou, LyricsPlus, [Unison](https://unison.betterlyrics.org) (Unison Community License) and [lrclib.net](https://lrclib.net).

---

## Disclaimer

The project does not modify players and does not bypass their protection: it reads public `MediaSession` metadata and renders lyrics in its own session. Use it on your own device.

---

Made by **[ShadowBonn21](https://github.com/ShadowBonn21/lyricbridge)** · fork by **Fuku856** · LyricBridge 0.6.0-fork · GPLv3
