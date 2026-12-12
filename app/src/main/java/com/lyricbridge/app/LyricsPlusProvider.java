package com.lyricbridge.app;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * LyricsPlus（YouLy+ のバックエンド、https://github.com/ibratabian17/lyricsplus）。
 * Apple Music・QQ Music・Spotify などをまとめて引く。日本の曲にも強い。
 *
 * 個人が運営する公開インスタンスしか無く、落ちていることがあるので、ミラーを順に試し、
 * 最後に応答したミラーを次回は先に使う（ミラーの一覧は MusicBeatSP を参考にした）。
 */
public final class LyricsPlusProvider implements LyricsProvider {

    static final String[] HOSTS = {
            "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.my.id",
            "https://lyricsplus.atomix.one",
    };
    private static final int TIMEOUT_MS = 6000;

    /** 最後に応答したミラー（プロセス内だけ覚える） */
    static volatile int lastGood = 0;

    /** 通信部分。テストでは差し替える。 */
    interface Fetcher {
        Net.Reply get(String url);
    }

    private static final Fetcher NET = url -> Net.getReply(url, TIMEOUT_MS);

    @Override
    public String id() {
        return LyricsSource.LYRICSPLUS;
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
        if (a.isEmpty()) {
            return null; // API はアーティストが無いと 400 を返す
        }
        String q = "/v2/lyrics/get?title=" + Net.enc(t) + "&artist=" + Net.enc(a);
        long wantMs = durationSec * 1000L;
        // 長さを付けると当たる曲が増える（日本の曲 33 曲で 26 → 27 曲）が、長さの近い別の人のカバーを
        // 選ぶこともある（Eve「廻廻奇譚」→ Roselia のカバー）。そのときは長さなしで聞き直す
        Map<String, Object> root = Json.obj(Json.parse(getAny(durationSec > 0 ? q + "&duration=" + durationSec : q)));
        if (durationSec > 0 && root != null && !sameSong(root, t, a, wantMs)) {
            root = Json.obj(Json.parse(getAny(q)));
        }
        if (root == null || !sameSong(root, t, a, wantMs)) {
            return null;
        }
        return toLrc(root, t, a);
    }

    /** サーバーが選んだ曲が同じ曲か。曲の情報が無ければサーバーを信じる。 */
    static boolean sameSong(Map<String, Object> root, String title, String artist, long wantMs) {
        Map<String, Object> meta = Json.obj(Json.obj(root, "processingTime"), "selectedSongMetadata");
        if (meta == null || Json.str(meta, "title") == null) {
            return true;
        }
        long candMs = Math.round(Json.num(meta, "duration", 0) * 1000);
        String ct = Json.str(meta, "title");
        // アーティストも付けて聞いているので、表記違い（Spitz / スピッツ）は曲名と長さで判断する
        return Match.score(title, artist, wantMs, ct, Json.str(meta, "artist"), candMs) >= 0
                || Match.aliasScore(title, wantMs, ct, candMs) >= 0;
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

    private List<Candidate> searchAll(String query, Track track) {
        List<Candidate> out = new ArrayList<>();
        // API は曲名とアーティストの両方が要る
        String[] parts = searchTerms(query, track);
        if (parts == null) {
            return out;
        }
        long durationSec = track != null && parts[1].equals(track.title) ? track.durationSec : 0L;
        Map<String, Object> root = Json.obj(Json.parse(getAny("/v2/lyrics/get?title=" + Net.enc(parts[1])
                + "&artist=" + Net.enc(parts[0]) + (durationSec > 0 ? "&duration=" + durationSec : ""))));
        String lrc = toLrc(root, parts[1], parts[0]);
        if (lrc == null) {
            return out;
        }
        Map<String, Object> meta = Json.obj(Json.obj(root, "processingTime"), "selectedSongMetadata");
        out.add(new Candidate(LyricsSource.LYRICSPLUS,
                meta == null ? parts[1] : Json.str(meta, "title"),
                meta == null ? parts[0] : Json.str(meta, "artist"),
                meta == null ? "" : Json.str(meta, "album"),
                meta == null ? 0L : Math.round(Json.num(meta, "duration", 0)),
                lrc, null));
        return out;
    }

    /**
     * 手動検索で使う [アーティスト, 曲名]。再生中の曲で探しているなら、プレイヤーが教えてくれた
     * アーティストと曲名を使う。そうでなければ「アーティスト - 曲名」の形のときだけ分けて使う。
     * どちらでもなければ null（このソースでは探さない）。
     */
    static String[] searchTerms(String query, Track track) {
        if (track != null && !track.artist.isEmpty() && !track.title.isEmpty()) {
            return new String[]{track.artist, track.title};
        }
        return query == null ? null : splitQuery(query.trim());
    }

    /** 「アーティスト - 曲名」を [アーティスト, 曲名] に。その形でなければ null。 */
    static String[] splitQuery(String query) {
        return Match.splitArtistTitle(query);
    }

    private static String getAny(String pathAndQuery) {
        return getAny(NET, pathAndQuery);
    }

    /**
     * 応答したミラーの本文。404（どのソースにも無い）と 400（条件が足りない）はミラーの答えなので、
     * ほかのミラーは試さない（止まっているミラーに行くと、通信失敗と区別できなくなる）。
     */
    static String getAny(Fetcher http, String pathAndQuery) {
        int start = lastGood;
        for (int k = 0; k < HOSTS.length; k++) {
            int idx = (start + k) % HOSTS.length;
            Net.Reply r = http.get(HOSTS[idx] + pathAndQuery);
            if (r.ok() && r.body.trim().startsWith("{")) {
                lastGood = idx;
                return r.body;
            }
            if (r.code == 404 || r.code == 400) {
                lastGood = idx;
                return null;
            }
        }
        return null;
    }

    /** lyrics[] の各行（time はミリ秒）から LRC を作る。同期していなければ null。 */
    static String toLrc(Map<String, Object> root, String title, String artist) {
        if (root == null) {
            return null;
        }
        List<Lrc.Line> lines = new ArrayList<>();
        boolean anyTime = false;
        for (Object o : Json.arr(root, "lyrics")) {
            Map<String, Object> line = Json.obj(o);
            double time = Json.num(line, "time", -1);
            if (time < 0) {
                continue;
            }
            String text = Json.str(line, "text");
            if (text == null || text.trim().isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Object s : Json.arr(line, "syllabus")) {
                    String part = Json.str(Json.obj(s), "text");
                    if (part != null) {
                        sb.append(part);
                    }
                }
                text = sb.toString();
            }
            text = text.replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) {
                continue;
            }
            if (time > 0) {
                anyTime = true;
            }
            lines.add(new Lrc.Line(Math.round(time), text));
        }
        if (!anyTime) {
            return null; // 時刻なしの歌詞
        }
        String lrc = Lrc.stripCredits(Lrc.build(lines), title, artist);
        return Lrc.hasTimedText(lrc) ? lrc : null;
    }
}
