import io

p = r'src\com\lyricbridge\app\MediaListener.java'
s = io.open(p, encoding='utf-8').read()

start_marker = "    private void publishProxy(String line, long posMs) {"
end_marker = """        if (state == PlaybackState.STATE_PLAYING) {
            startSilentAudio();
        } else {
            stopSilentAudio();
        }
    }"""

i = s.index(start_marker)
j = s.index(end_marker, i) + len(end_marker)

new = '''    private void publishProxy(String line, long posMs) {
        String raw = lrcRaw;
        boolean hasLyrics = raw != null && !raw.trim().isEmpty();
        if (!hasLyrics) {
            raw = "";
        }
        ensureProxy();
        String head = line != null && !line.isEmpty() ? line : title;

        String sig = trackKey + "\\u0000" + (hasLyrics ? head : "-") + "\\u0000"
                + artLoadedFor + "\\u0000" + (artBitmap != null) + "\\u0000" + artSeq;

        if (!sig.equals(lastMetaSig)) {
            lastMetaSig = sig;

            MediaMetadata.Builder mb = new MediaMetadata.Builder();
            mb.putText(MediaMetadata.METADATA_KEY_TITLE, title);
            mb.putText(MediaMetadata.METADATA_KEY_ARTIST, artist);
            mb.putText(MediaMetadata.METADATA_KEY_ALBUM, title);
            mb.putText("ucar.media.metadata.UCAR_TITLE", title);
            mb.putText("ucar.media.metadata.UCAR_ARTIST", artist);
            mb.putString(MediaMetadata.METADATA_KEY_MEDIA_ID,
                    Integer.toHexString(trackKey.hashCode()));

            int songId = Math.abs((title + artist).hashCode());
            if (hasLyrics) {
                mb.putText("ucar.media.metadata.LYRICS_WHOLE", raw);
                mb.putString("lyricInfo", infoJson(title, artist, raw, false, songId));
            } else {
                // Текста нет: явно сообщаем об этом. Раньше мы вообще не
                // публиковали метаданные, и система продолжала показывать
                // строки предыдущего трека, а состояние "залипало".
                mb.putString("lyricInfo", infoJson(title, artist, "", true, songId));
            }

            android.graphics.Bitmap artBmp = artBitmap;
            if (artBmp != null) {
                mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBmp);
                mb.putBitmap(MediaMetadata.METADATA_KEY_ART, artBmp);
            }
            if (!artUri.isEmpty()) {
                mb.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, artUri);
                if (artBmp == null && !artUri.equals(artLoadedFor)) {
                    loadArt(artUri);
                }
            }
            if (durMs > 0) {
                mb.putLong(MediaMetadata.METADATA_KEY_DURATION, durMs);
            }
            proxy.setMetadata(mb.build());
            Log.i(TAG, "PUB pos=" + posMs + " lyrics=" + hasLyrics + " head=" + head);
        }

        PlaybackState st = controller == null ? null : controller.getPlaybackState();
        int state = st != null && st.getState() == PlaybackState.STATE_PLAYING
                ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;

        if (state != lastPushState || forcePush) {
            lastPushState = state;
            lastPushPos = posMs;
            forcePush = false;
            proxy.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                    .setState(state, posMs, state == PlaybackState.STATE_PLAYING ? 1f : 0f)
                    .build());
        }
        proxyPublished = true;

        if (state == PlaybackState.STATE_PLAYING) {
            startSilentAudio();
        } else {
            stopSilentAudio();
        }
    }

    /** JSON для ключа lyricInfo — ровно та схема, что читает SystemUI. */
    private static String infoJson(String song, String artist, String lyric,
                                   boolean noLyric, int songId) {
        return "{\\"songName\\":\\"" + esc(song) + "\\","
                + "\\"noLyric\\":" + noLyric + ","
                + "\\"lyricType\\":0,"
                + "\\"transLyric\\":\\"\\","
                + "\\"txtLyric\\":\\"\\","
                + "\\"artist\\":\\"" + esc(artist) + "\\","
                + "\\"lyric\\":\\"" + esc(lyric) + "\\","
                + "\\"id\\":0,"
                + "\\"songId\\":" + songId + "}";
    }'''

s = s[:i] + new + s[j:]
io.open(p, 'w', encoding='utf-8').write(s)
print("publishProxy replaced, len", len(s))
