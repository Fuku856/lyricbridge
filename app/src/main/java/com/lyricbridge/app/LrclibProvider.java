package com.lyricbridge.app;

import java.io.IOException;
import java.util.List;

/** lrclib.net（有志が投稿する公開データベース）。 */
final class LrclibProvider implements LyricsProvider {

    @Override
    public String id() {
        return LyricsSource.LRCLIB;
    }

    @Override
    public Lookup fetch(String artist, String title, long durationSec, FetchToken token) {
        Lookup l = LyricsApi.fetch(artist, title, durationSec, token);
        if (l.kind != Lookup.Kind.FOUND) {
            return l;
        }
        // 中国系のソースから転載された歌詞は「作词 : 〇〇」の行を含むことがある
        String lrc = Lrc.stripCredits(l.raw, title, artist);
        return lrc != null && Lrc.hasTimedText(lrc) ? Lookup.of(lrc) : Lookup.NOT_FOUND;
    }

    @Override
    public List<Candidate> search(String query) throws IOException {
        return LyricsApi.search(query);
    }
}
