package com.lyricbridge.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * 酷狗音乐（KuGou）の歌詞。キー不要で、J-POP・アニソン・ボカロの公式歌詞が多い。
 * 非公式の API なので、仕様が変わったら null を返して次のソースに任せる。
 *
 * 1. 曲を検索して、長さとアーティストが合う曲の hash を得る
 * 2. hash で歌詞の候補を引く（だめならキーワード＋長さで引く）
 * 3. LRC をダウンロード（base64）
 */
public final class KugouProvider implements LyricsProvider {

    private static final String SONG_SEARCH = "https://mobileservice.kugou.com/api/v3/search/song";
    private static final String LYRIC_SEARCH = "https://lyrics.kugou.com/search";
    private static final String LYRIC_DOWNLOAD = "https://lyrics.kugou.com/download";
    private static final int TIMEOUT_MS = 6000;
    private static final int MAX_HASHES = 3;
    private static final int MAX_SEARCH_RESULTS = 5;
    /** 1 回の取得で送るリクエストの上限（つながりにくいときに長く待たせない） */
    private static final int MAX_REQUESTS = 8;

    /** 曲または歌詞の候補 1 件。 */
    static final class Hit {
        final String title;
        final String artist;
        final long durationMs;
        /** 曲検索なら hash、歌詞検索なら id */
        final String key;
        final String accessKey;

        Hit(String title, String artist, long durationMs, String key, String accessKey) {
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.durationMs = durationMs;
            this.key = key;
            this.accessKey = accessKey;
        }
    }

    @Override
    public String id() {
        return LyricsSource.KUGOU;
    }

    @Override
    public Lookup fetch(String artist, String title, long durationSec, FetchToken token) {
        Net.begin(token);
        try {
            return Net.lookup(find(artist, title, durationSec));
        } finally {
            Net.end();
        }
    }

    /** 同期歌詞（LRC）。見つからなければ null。 */
    String find(String artist, String title, long durationSec) {
        if (title == null || title.trim().isEmpty()) {
            return null;
        }
        String t = title.trim();
        String a = artist == null ? "" : artist.trim();
        long wantMs = durationSec > 0 ? durationSec * 1000L : 0L;
        String keyword = (Match.stripBrackets(t) + " " + Match.primaryArtist(a)).trim();
        int[] budget = {MAX_REQUESTS};

        // 1-2. 曲の hash から歌詞を引く（曲そのものに紐づくので取り違えが少ない）
        // 曲の検索はアーティストも入れて引くので、KuGou 側の表記（Spitz、米津玄師）でも同じ曲とみなせる
        List<Hit> songs = ranked(parseSongs(get(budget, SONG_SEARCH
                + "?format=json&page=1&pagesize=8&showtype=1&keyword=" + Net.enc(keyword))), t, a, wantMs, true);
        for (int k = 0; k < songs.size() && k < MAX_HASHES; k++) {
            Hit song = songs.get(k);
            long dur = wantMs > 0 ? wantMs : song.durationMs;
            List<Hit> lyrics = parseLyricCandidates(get(budget, LYRIC_SEARCH + "?ver=1&man=yes&client=pc&hash="
                    + Net.enc(song.key) + (dur > 0 ? "&duration=" + dur : "")));
            String lrc = firstDownload(budget, lyrics, t, a);
            if (lrc != null) {
                return lrc;
            }
        }

        // 3. キーワード＋長さで歌詞を直接探す
        List<Hit> byKeyword = ranked(parseLyricCandidates(get(budget, LYRIC_SEARCH + "?ver=1&man=yes&client=pc&keyword="
                + Net.enc(Match.primaryArtist(a) + " - " + Match.stripBrackets(t))
                + (wantMs > 0 ? "&duration=" + wantMs : ""))), t, a, wantMs);
        return byKeyword.isEmpty() ? null : firstDownload(budget, byKeyword.subList(0, 1), t, a);
    }

    /**
     * 残りの回数があり、ここまで通信に失敗していなければ GET する。
     * 失敗したら残りは送らない（つながらないときにタイムアウトを重ねて待たせない）。
     */
    private static String get(int[] budget, String url) {
        if (budget[0] <= 0 || Net.failed()) {
            return null;
        }
        budget[0]--;
        return Net.get(url, TIMEOUT_MS);
    }

    private static String firstDownload(int[] budget, List<Hit> candidates, String title, String artist) {
        for (Hit c : candidates) {
            String lrc = download(budget, c, title, artist);
            if (lrc != null) {
                return lrc;
            }
        }
        return null;
    }

    @Override
    public List<Candidate> search(String query) throws IOException {
        return search(query, null);
    }

    @Override
    public List<Candidate> search(String query, Track track) throws IOException {
        Net.begin(null);
        try {
            return Net.results(searchAll(query, track));
        } finally {
            Net.end();
        }
    }

    /**
     * 手動検索。歌詞の検索は曲名だけ・「アーティスト 曲名」ではほとんど当たらない（日本の曲 33 曲で 0 / 16 曲）。
     * 曲の検索は「曲名 アーティスト」で 33 曲、「アーティスト 曲名」で 32 曲当たるので、曲から歌詞を引く。
     */
    private List<Candidate> searchAll(String query, Track track) {
        List<Candidate> out = new ArrayList<>();
        String keyword = track != null && !track.title.isEmpty()
                ? (Match.stripBrackets(track.title) + " " + Match.primaryArtist(track.artist)).trim()
                : query == null ? "" : query.trim();
        if (keyword.isEmpty()) {
            return out;
        }
        int[] budget = {1 + 2 * MAX_SEARCH_RESULTS};
        List<Hit> songs = parseSongs(get(budget, SONG_SEARCH
                + "?format=json&page=1&pagesize=8&showtype=1&keyword=" + Net.enc(keyword)));
        for (int k = 0; k < songs.size() && out.size() < MAX_SEARCH_RESULTS; k++) {
            Hit song = songs.get(k);
            List<Hit> lyrics = parseLyricCandidates(get(budget, LYRIC_SEARCH + "?ver=1&man=yes&client=pc&hash="
                    + Net.enc(song.key) + (song.durationMs > 0 ? "&duration=" + song.durationMs : "")));
            if (lyrics.isEmpty()) {
                continue;
            }
            String lrc = download(budget, lyrics.get(0), song.title, song.artist);
            if (lrc == null) {
                continue; // 取れなかった（中身の無いカードは並べない）
            }
            out.add(new Candidate(LyricsSource.KUGOU, song.title, song.artist, "",
                    song.durationMs > 0 ? Math.round(song.durationMs / 1000.0) : 0L, lrc, null));
        }
        if (!out.isEmpty()) {
            return out;
        }
        return searchLyrics(query);
    }

    /** 曲が見つからなかったときの手動検索：歌詞を直接キーワードで探す。 */
    private List<Candidate> searchLyrics(String query) {
        List<Candidate> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return out;
        }
        int[] budget = {1 + MAX_SEARCH_RESULTS};
        List<Hit> hits = parseLyricCandidates(get(budget, LYRIC_SEARCH + "?ver=1&man=yes&client=pc&keyword="
                + Net.enc(query.trim())));
        for (int k = 0; k < hits.size() && k < MAX_SEARCH_RESULTS; k++) {
            Hit h = hits.get(k);
            String lrc = download(budget, h, h.title, h.artist);
            if (lrc == null) {
                continue;
            }
            out.add(new Candidate(LyricsSource.KUGOU, h.title, h.artist, "",
                    h.durationMs > 0 ? Math.round(h.durationMs / 1000.0) : 0L, lrc, null));
        }
        return out;
    }

    /** Match の点数が付いた候補だけを、点の高い順に。 */
    static List<Hit> ranked(List<Hit> hits, String title, String artist, long wantMs) {
        return ranked(hits, title, artist, wantMs, false);
    }

    /**
     * @param allowAlias アーティストの表記が違っても、曲名が同じで長さがほぼ同じなら残す
     *                   （{@link Match#aliasScore}）。ただし、そうした候補のアーティストが
     *                   食い違う（別の人のカバーが混ざる）ときは、取り違えを避けて残さない
     */
    static List<Hit> ranked(List<Hit> hits, String title, String artist, long wantMs, boolean allowAlias) {
        List<Hit> ok = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        List<Hit> aliases = new ArrayList<>();
        for (Hit h : hits) {
            int sc = Match.score(title, artist, wantMs, h.title, h.artist, h.durationMs);
            if (sc < 0 && allowAlias) {
                sc = Match.aliasScore(title, wantMs, h.title, h.durationMs);
                if (sc >= 0) {
                    aliases.add(h);
                }
            }
            if (sc < 0) {
                continue;
            }
            int pos = 0;
            while (pos < scores.size() && scores.get(pos) >= sc) {
                pos++; // 同点は API の順を保つ
            }
            ok.add(pos, h);
            scores.add(pos, sc);
        }
        if (!aliases.isEmpty() && !sameArtists(aliases)) {
            ok.removeAll(aliases);
        }
        return ok;
    }

    /** どの候補のアーティストも、最初の候補のアーティストと重なるか。 */
    private static boolean sameArtists(List<Hit> hits) {
        List<String> first = Match.artists(hits.get(0).artist);
        for (Hit h : hits) {
            if (!Match.artistOverlap(first, Match.artists(h.artist))) {
                return false;
            }
        }
        return true;
    }

    static List<Hit> parseSongs(String body) {
        List<Hit> out = new ArrayList<>();
        Map<String, Object> data = Json.obj(Json.obj(Json.parse(body)), "data");
        for (Object o : Json.arr(data, "info")) {
            Map<String, Object> m = Json.obj(o);
            String hash = Json.str(m, "hash");
            if (hash == null || hash.isEmpty()) {
                continue;
            }
            double sec = Json.num(m, "duration", 0);
            out.add(new Hit(stripTags(Json.str(m, "songname")), stripTags(Json.str(m, "singername")),
                    Math.round(sec * 1000), hash, null));
        }
        return out;
    }

    static List<Hit> parseLyricCandidates(String body) {
        List<Hit> out = new ArrayList<>();
        for (Object o : Json.arr(Json.obj(Json.parse(body)), "candidates")) {
            Map<String, Object> m = Json.obj(o);
            String id = Json.str(m, "id");
            String key = Json.str(m, "accesskey");
            if (id == null || key == null) {
                continue;
            }
            out.add(new Hit(Json.str(m, "song"), Json.str(m, "singer"),
                    Math.round(Json.num(m, "duration", 0)), id, key));
        }
        return out;
    }

    private static String download(int[] budget, Hit h, String title, String artist) {
        String body = get(budget, LYRIC_DOWNLOAD + "?ver=1&client=pc&fmt=lrc&charset=utf8&id=" + Net.enc(h.key)
                + "&accesskey=" + Net.enc(h.accessKey));
        return decodeDownload(body, title, artist);
    }

    /** ダウンロード応答の content（base64 の LRC）を取り出して整える。使えなければ null。 */
    static String decodeDownload(String body, String title, String artist) {
        String content = Json.str(Json.obj(Json.parse(body)), "content");
        if (content == null || content.isEmpty()) {
            return null;
        }
        String lrc;
        try {
            lrc = new String(Base64.getMimeDecoder().decode(content), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (lrc.startsWith("﻿")) {
            lrc = lrc.substring(1);
        }
        if (isInstrumentalNotice(lrc)) {
            return null;
        }
        lrc = Lrc.stripCredits(lrc, title, artist);
        return Lrc.hasTimedText(lrc) ? lrc : null;
    }

    /** 「纯音乐，请欣赏」（インスト曲の案内）だけの歌詞。 */
    static boolean isInstrumentalNotice(String lrc) {
        List<Lrc.Line> lines = Lrc.parse(lrc);
        if (lines.isEmpty() || lines.size() > 3) {
            return false;
        }
        for (Lrc.Line l : lines) {
            if (!l.text.contains("纯音乐") && !l.text.contains("欣赏")) {
                return false;
            }
        }
        return true;
    }

    private static String stripTags(String s) {
        return s == null ? null : s.replaceAll("<[^>]+>", "").trim();
    }
}
