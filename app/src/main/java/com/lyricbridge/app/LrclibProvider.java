package com.lyricbridge.app;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
        return lrc != null && Lrc.hasTimedText(lrc) ? Lookup.of(lrc, l.partial, l.incomplete) : Lookup.NOT_FOUND;
    }

    @Override
    public List<Candidate> search(String query) throws IOException {
        return LyricsApi.search(query);
    }

    /**
     * 再生中の曲で探しているなら、曲名とアーティストを分けた検索を先に並べる。
     * 自由検索（「アーティスト 曲名」）は見つかる曲の数は同じでも、目的の曲が先頭に来にくい
     * （日本の曲 33 曲で、先頭に来たのは自由検索 13 曲、分けた検索 29 曲）。
     */
    @Override
    public List<Candidate> search(String query, Track track) throws IOException {
        if (track == null || track.title.isEmpty()) {
            return search(query);
        }
        List<Candidate> out = new ArrayList<>();
        IOException fieldsError = null;
        try {
            out.addAll(LyricsApi.searchFields(track.title, track.artist));
        } catch (IOException e) {
            fieldsError = e; // 自由検索の結果だけでも出す
        }
        Set<String> seen = new HashSet<>();
        for (Candidate c : out) {
            seen.add(key(c));
        }
        List<Candidate> free;
        try {
            free = search(query);
        } catch (IOException e) {
            if (fieldsError != null) {
                throw e; // どちらも通信できなかった
            }
            return out;
        }
        for (Candidate c : free) {
            if (seen.add(key(c))) {
                out.add(c);
            }
        }
        return out;
    }

    private static String key(Candidate c) {
        return c.trackName + "\n" + c.artistName + "\n" + c.durationSec + "\n" + c.syncedLyrics;
    }
}
