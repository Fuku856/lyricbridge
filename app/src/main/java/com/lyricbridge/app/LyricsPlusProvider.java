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
    private static volatile int lastGood = 0;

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
        StringBuilder q = new StringBuilder("/v2/lyrics/get?title=").append(Net.enc(t));
        if (!a.isEmpty()) {
            q.append("&artist=").append(Net.enc(a));
        }
        if (durationSec > 0) {
            q.append("&duration=").append(durationSec);
        }
        Map<String, Object> root = Json.obj(Json.parse(getAny(q.toString())));
        if (root == null) {
            return null;
        }
        // サーバーが選んだ曲が本当に同じ曲か確かめる（分からなければサーバーを信じる）
        Map<String, Object> meta = Json.obj(Json.obj(root, "processingTime"), "selectedSongMetadata");
        if (meta != null && Json.str(meta, "title") != null) {
            long candMs = Math.round(Json.num(meta, "duration", 0) * 1000);
            if (Match.score(t, a, durationSec * 1000L, Json.str(meta, "title"), Json.str(meta, "artist"), candMs) < 0) {
                return null;
            }
        }
        return toLrc(root, t, a);
    }

    @Override
    public List<Candidate> search(String query) throws IOException {
        Net.begin(null);
        try {
            return Net.results(searchAll(query));
        } finally {
            Net.end();
        }
    }

    private List<Candidate> searchAll(String query) {
        List<Candidate> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return out;
        }
        // 曲名とアーティストを分けられないので、全体を曲名として渡す
        Map<String, Object> root = Json.obj(Json.parse(getAny("/v2/lyrics/get?title=" + Net.enc(query.trim()))));
        String lrc = toLrc(root, query.trim(), "");
        if (lrc == null) {
            return out;
        }
        Map<String, Object> meta = Json.obj(Json.obj(root, "processingTime"), "selectedSongMetadata");
        out.add(new Candidate(LyricsSource.LYRICSPLUS,
                meta == null ? query.trim() : Json.str(meta, "title"),
                meta == null ? "" : Json.str(meta, "artist"),
                meta == null ? "" : Json.str(meta, "album"),
                meta == null ? 0L : Math.round(Json.num(meta, "duration", 0)),
                lrc, null));
        return out;
    }

    private static String getAny(String pathAndQuery) {
        int start = lastGood;
        for (int k = 0; k < HOSTS.length; k++) {
            int idx = (start + k) % HOSTS.length;
            String body = Net.get(HOSTS[idx] + pathAndQuery, TIMEOUT_MS);
            if (body != null && body.trim().startsWith("{")) {
                lastGood = idx;
                return body;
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
