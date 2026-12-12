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
        StringBuilder url = new StringBuilder(BASE).append("/lyrics?song=").append(Net.enc(t));
        if (!a.isEmpty()) {
            url.append("&artist=").append(Net.enc(a));
        }
        if (durationSec > 0) {
            url.append("&duration=").append(durationSec); // サーバー側で ±2 秒に絞る
        }
        Map<String, Object> data = data(Net.get(url.toString(), TIMEOUT_MS));
        if (data == null) {
            return null;
        }
        // サーバーの照合に加えて、こちらでも同じ曲か確かめる
        long candMs = Math.round(Json.num(data, "duration", 0) * 1000);
        if (Match.score(t, a, durationSec * 1000L, Json.str(data, "song"), Json.str(data, "artist"), candMs) < 0) {
            return null;
        }
        return toLrc(data);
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
                    Json.str(full, "album"), Math.round(sec), toLrc(full), null));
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

    /** 応答の data を、クレジット付きの LRC にする。同期していなければ null。 */
    static String toLrc(Map<String, Object> data) {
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
        withCredit.add(new Lrc.Line(last + CREDIT_GAP_MS, creditLine(clean(name))));
        StringBuilder sb = new StringBuilder();
        if (name != null && !name.isEmpty()) {
            sb.append("[by:").append(clean(name)).append("]\n");
        }
        sb.append('[').append(TAG_KEY).append(':').append(clean(videoId)).append(',').append(clean(keyId)).append("]\n");
        sb.append(Lrc.build(withCredit));
        return sb.toString();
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
