package com.lyricbridge.app;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Unison（https://unison.betterlyrics.org）。Better Lyrics の利用者が投稿・投票してつくる歌詞 DB。
 *
 * データは Unison Community License 1.0。オープンソースで無料のアプリなら使えるが、
 * 歌詞を見せる所で「Lyrics from Unison · submitted by 投稿者」を出す必要がある。
 * そのため、LRC の最後にクレジット行を足し、リンク用の情報をヘッダタグに残す:
 *   [by:投稿者名]
 *   [unison:videoId,keyId]
 */
public final class UnisonProvider implements LyricsProvider {

    private static final String BASE = "https://unison.betterlyrics.org";
    static final String TAG_KEY = "unison";
    private static final int TIMEOUT_MS = 6000;
    private static final int MAX_SEARCH_RESULTS = 3;
    /** 最後の行からクレジット行までの間 */
    private static final long CREDIT_GAP_MS = 4000L;
    /** 曲の終わりに近すぎるときは、最後の行からこれだけ空けて出す */
    private static final long CREDIT_MIN_GAP_MS = 500L;
    /** 曲が終わる前に出し終えるための余裕 */
    private static final long CREDIT_END_MARGIN_MS = 1500L;

    @Override
    public String id() {
        return LyricsSource.UNISON;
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
        long wantMs = durationSec * 1000L;
        // 長さは送らない。サーバーは ±2 秒で絞るので、少し長さの違う版で外れる（YOASOBI「アイドル」）。
        // 同じ曲かどうかはこちらで確かめる（長さは ±15 秒まで）
        StringBuilder url = new StringBuilder(BASE).append("/lyrics?song=").append(Net.enc(t));
        if (!a.isEmpty()) {
            url.append("&artist=").append(Net.enc(a));
        }
        Map<String, Object> data = data(Net.get(url.toString(), TIMEOUT_MS));
        if (data == null || pickScore(data, t, a, wantMs) < 0) {
            // アーティストの表記が違うと当たらない（Official髭男dism / Official Hige Dandism）。曲名で検索して照合する
            data = searchByTitle(t, a, wantMs);
        }
        if (data == null) {
            return null;
        }
        long candMs = Math.round(Json.num(data, "duration", 0) * 1000);
        return toLrc(data, durationSec > 0 ? wantMs : candMs);
    }

    /** 同じ曲としての点。違う曲なら -1。 */
    static int pickScore(Map<String, Object> item, String title, String artist, long wantMs) {
        long candMs = Math.round(Json.num(item, "duration", 0) * 1000);
        String ct = Json.str(item, "song");
        return Math.max(Match.score(title, artist, wantMs, ct, Json.str(item, "artist"), candMs),
                Match.aliasScore(title, wantMs, ct, candMs));
    }

    /** 曲名で検索し、いちばん合う曲の歌詞（data）。無ければ null。 */
    private static Map<String, Object> searchByTitle(String title, String artist, long wantMs) {
        Map<String, Object> root = Json.obj(Json.parse(Net.get(BASE + "/lyrics/search?q=" + Net.enc(title), TIMEOUT_MS)));
        if (root == null || !Json.bool(root, "success")) {
            return null;
        }
        String bestId = null;
        int best = -1;
        for (Object o : Json.arr(root, "data")) {
            Map<String, Object> item = Json.obj(o);
            if ("plain".equalsIgnoreCase(Json.str(item, "syncType"))) {
                continue; // 同期の無い登録はロック画面に出せない
            }
            int sc = pickScore(item, title, artist, wantMs);
            if (sc > best && Json.str(item, "id") != null) {
                best = sc;
                bestId = Json.str(item, "id");
            }
        }
        if (bestId == null) {
            return null;
        }
        // 照合は検索結果で済んでいる（本文の応答には長さが無いことがあり、照合し直すと表記違いで外れる）
        return data(Net.get(BASE + "/lyrics/" + Net.enc(bestId), TIMEOUT_MS));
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
        Map<String, Object> root = Json.obj(Json.parse(Net.get(BASE + "/lyrics/search?q=" + Net.enc(query.trim()), TIMEOUT_MS)));
        if (root == null || !Json.bool(root, "success")) {
            return out;
        }
        List<Object> items = Json.arr(root, "data");
        for (int k = 0; k < items.size() && k < MAX_SEARCH_RESULTS; k++) {
            Map<String, Object> item = Json.obj(items.get(k));
            String id = Json.str(item, "id");
            if (id == null) {
                continue;
            }
            Map<String, Object> full = data(Net.get(BASE + "/lyrics/" + Net.enc(id), TIMEOUT_MS));
            if (full == null) {
                continue;
            }
            double sec = Json.num(item, "duration", Json.num(full, "duration", 0));
            out.add(new Candidate(LyricsSource.UNISON, Json.str(full, "song"), Json.str(full, "artist"),
                    Json.str(full, "album"), Math.round(sec), toLrc(full, Math.round(sec * 1000)), null));
        }
        return out;
    }

    private static Map<String, Object> data(String body) {
        Map<String, Object> root = Json.obj(Json.parse(body));
        if (root == null || !Json.bool(root, "success")) {
            return null;
        }
        return Json.obj(root, "data");
    }

    static String toLrc(Map<String, Object> data) {
        return toLrc(data, 0L);
    }

    /**
     * 応答の data を、クレジット付きの LRC にする。同期していなければ null。
     *
     * @param durationMs 曲の長さ（分からなければ 0）。クレジット行が曲の終わりより後にならないようにする
     */
    static String toLrc(Map<String, Object> data, long durationMs) {
        String lyrics = Json.str(data, "lyrics");
        if (lyrics == null || lyrics.trim().isEmpty() || "plain".equalsIgnoreCase(Json.str(data, "syncType"))) {
            return null;
        }
        String lrc = "ttml".equalsIgnoreCase(Json.str(data, "format")) ? XmlLyrics.ttmlToLrc(lyrics) : lyrics;
        List<Lrc.Line> lines = Lrc.parse(lrc);
        if (lines.isEmpty()) {
            return null;
        }
        Map<String, Object> submitter = Json.obj(data, "submitter");
        String name = Json.str(submitter, "displayName");
        String keyId = Json.str(submitter, "keyId");
        String videoId = Json.str(data, "videoId");

        List<Lrc.Line> withCredit = new ArrayList<>(lines);
        long last = lines.get(lines.size() - 1).timeMs;
        withCredit.add(new Lrc.Line(creditTime(last, durationMs), creditLine(clean(name))));
        StringBuilder sb = new StringBuilder();
        if (name != null && !name.isEmpty()) {
            sb.append("[by:").append(clean(name)).append("]\n");
        }
        sb.append('[').append(TAG_KEY).append(':').append(clean(videoId)).append(',').append(clean(keyId)).append("]\n");
        sb.append(Lrc.build(withCredit));
        return sb.toString();
    }

    /** クレジット行の時刻。最後の行の 4 秒後。ただし曲の終わりの 1.5 秒前までに出す。 */
    static long creditTime(long lastMs, long durationMs) {
        long at = lastMs + CREDIT_GAP_MS;
        if (durationMs > 0 && at > durationMs - CREDIT_END_MARGIN_MS) {
            at = Math.max(lastMs + CREDIT_MIN_GAP_MS, durationMs - CREDIT_END_MARGIN_MS);
        }
        return at;
    }

    static String creditLine(String submitter) {
        return submitter == null || submitter.isEmpty()
                ? "Lyrics from Unison"
                : "Lyrics from Unison · submitted by " + submitter;
    }

    /** Unison の歌詞なら、クレジットのリンク先 [曲ページ, 投稿者ページ]。違えば null。 */
    public static String[] creditLinks(String raw) {
        String v = Lrc.tag(raw, TAG_KEY);
        if (v == null) {
            return null;
        }
        String[] parts = v.split(",", -1);
        String video = parts.length > 0 ? parts[0].trim() : "";
        String key = parts.length > 1 ? parts[1].trim() : "";
        return new String[]{
                video.isEmpty() ? BASE : BASE + "/song/" + video,
                key.isEmpty() ? null : BASE + "/curator/" + key,
        };
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\[\\]\\r\\n,]", " ").trim();
    }
}
