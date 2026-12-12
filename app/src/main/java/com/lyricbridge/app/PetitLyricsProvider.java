package com.lyricbridge.app;

import android.util.Log;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * プチリリ（petitlyrics.com、SyncPower）。日本の曲の同期歌詞に一番強い。
 *
 * 取得方法は MusicBeatSP（https://github.com/Kdroidwin/MusicBeatSP, GPLv3）の
 * data/lyrics/PetitLyrics.kt を参考にした。
 *
 * clientAppId はソースに書かない。local.properties の petit.clientAppId か、
 * 環境変数 PETIT_CLIENT_APP_ID からビルド時に BuildConfig に入る（app/build.gradle.kts）。
 * 空ならこのソースは使わない。
 */
public final class PetitLyricsProvider implements LyricsProvider {

    private static final String TAG = "LyricBridge";
    private static final String URL = "https://p1.petitlyrics.com/api/GetPetitLyricsData.php";
    private static final String TERMINAL_TYPE = "10";
    /** 単語同期の XML（wsy） */
    private static final int TYPE_WORD_SYNC = 3;
    /** 時刻なしのテキスト */
    private static final int TYPE_PLAIN = 1;
    private static final int TIMEOUT_MS = 6000;
    /** 1 曲を探すのに送る POST の上限 */
    private static final int MAX_REQUESTS = 6;

    /** 応答の song 要素 1 件。 */
    static final class Song {
        final String lyricsId;
        final String title;
        final String artist;
        final String album;
        final long durationMs;
        final int lyricsType;
        final String lyricsData;

        Song(String lyricsId, String title, String artist, String album, long durationMs,
             int lyricsType, String lyricsData) {
            this.lyricsId = lyricsId;
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.album = album == null ? "" : album.trim();
            this.durationMs = durationMs;
            this.lyricsType = lyricsType;
            this.lyricsData = lyricsData;
        }
    }

    private final String clientAppId;

    public PetitLyricsProvider() {
        this(BuildConfig.PETIT_CLIENT_APP_ID);
    }

    PetitLyricsProvider(String clientAppId) {
        this.clientAppId = clientAppId == null ? "" : clientAppId.trim();
    }

    /** 応答の status：成功 */
    static final String STATUS_OK = "00000000";
    /** 応答の status：ID が無い・無効（実際の応答で確かめた値） */
    static final String STATUS_NO_ID = "8150f001";
    static final String STATUS_BAD_ID = "8170f003";
    private static final java.util.regex.Pattern STATUS =
            java.util.regex.Pattern.compile("<status>\\s*([^<\\s]*)\\s*</status>");

    /** 最後に受け取った、成功でない status。成功の応答が来たら null に戻る（設定画面の表示用） */
    private static volatile String lastError;

    /** ビルドに clientAppId が入っているか（設定画面の「未設定」表示用）。 */
    public static boolean configured() {
        return !BuildConfig.PETIT_CLIENT_APP_ID.trim().isEmpty();
    }

    /** 最後の応答が成功でなければ、その status（例 "8170f003"）。問題が無ければ null */
    public static String lastError() {
        return lastError;
    }

    /** status が「ID が無い・無効」を表すか */
    public static boolean isIdError(String status) {
        return STATUS_BAD_ID.equalsIgnoreCase(status) || STATUS_NO_ID.equalsIgnoreCase(status);
    }

    /** 応答の status。読めなければ null */
    static String status(String xml) {
        if (xml == null) {
            return null;
        }
        java.util.regex.Matcher m = STATUS.matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    /**
     * 応答を確かめる。成功でない status（ID の拒否など）なら記録し、この取得を失敗（ERROR）にして true を返す。
     * 通信できなかった（xml が null）ときは何もしない（Net が失敗を記録済み）。
     */
    static boolean refused(String xml) {
        String st = status(xml);
        if (st == null) {
            return false; // 通信の失敗、または status の無い応答（中身で判断する）
        }
        if (STATUS_OK.equals(st)) {
            lastError = null;
            return false;
        }
        lastError = st;
        Net.fail();
        Log.w(TAG, "petitlyrics: refused with status " + st + (isIdError(st) ? " (client ID missing or invalid)" : ""));
        return true;
    }

    @Override
    public String id() {
        return LyricsSource.PETIT;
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
        if (clientAppId.isEmpty() || title == null || title.trim().isEmpty()) {
            return null;
        }
        String t = title.trim();
        String a = artist == null ? "" : artist.trim();
        long wantMs = durationSec > 0 ? durationSec * 1000L : 0L;
        int budget = MAX_REQUESTS;

        // 曲名＋アーティスト：そのまま → 括弧を外す → 先頭のアーティストだけ。最後に曲名だけ
        List<String[]> queries = new ArrayList<>();
        addQuery(queries, t, a);
        addQuery(queries, Match.stripBrackets(t), a);
        addQuery(queries, t, Match.primaryArtist(a));
        addQuery(queries, t, "");
        addQuery(queries, Match.stripBrackets(t), "");

        Song best = null;
        for (String[] q : queries) {
            if (budget <= 1) {
                break; // 本文の取得に 1 回残す
            }
            budget--;
            String xml = searchRaw(q[0], q[1], q[1].isEmpty() ? 10 : 3);
            if (refused(xml)) {
                return null; // ID が拒否されたら、ほかの形で聞いても同じなので止める
            }
            List<Song> songs = parseSongs(xml);
            best = pick(songs, t, a, wantMs);
            if (best != null) {
                break;
            }
        }
        if (best == null) {
            return null;
        }
        String lrc = toLrc(best);
        if (lrc == null && best.lyricsId != null && budget > 0) {
            // 検索結果に本文が無い（または別の形式）ときは ID で取り直す
            String xml = byIdRaw(best.lyricsId);
            List<Song> detail = refused(xml) ? new ArrayList<>() : parseSongs(xml);
            if (!detail.isEmpty()) {
                lrc = toLrc(detail.get(0));
            }
        }
        if (lrc == null) {
            Log.i(TAG, "petitlyrics: no word-synced lyrics for " + best.lyricsId + " (type " + best.lyricsType + ")");
        }
        return lrc;
    }

    private static void addQuery(List<String[]> out, String title, String artist) {
        if (title == null || title.isEmpty()) {
            return;
        }
        for (String[] q : out) {
            if (q[0].equals(title) && q[1].equals(artist)) {
                return;
            }
        }
        out.add(new String[]{title, artist == null ? "" : artist});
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
     * 手動検索で送る [アーティスト, 曲名]（アーティストは空のことがある）。
     * 再生中の曲で探しているなら、プレイヤーが教えてくれた曲名とアーティストを分けて送る。
     * 「アーティスト - 曲名」の形ならそれを分け、どちらでもなければ検索語の全体を曲名として送る。
     */
    static String[] searchTerms(String query, Track track) {
        if (track != null && !track.title.isEmpty()) {
            return new String[]{track.artist, track.title};
        }
        String q = query == null ? "" : query.trim();
        String[] split = Match.splitArtistTitle(q);
        return split != null ? split : new String[]{"", q};
    }

    private List<Candidate> searchAll(String query, Track track) {
        List<Candidate> out = new ArrayList<>();
        String[] terms = searchTerms(query, track);
        if (clientAppId.isEmpty() || terms[1].isEmpty()) {
            return out;
        }
        String xml = searchRaw(terms[1], terms[0], 10);
        if (refused(xml)) {
            return out; // 空 + 失敗 → 「通信できなかった」と出る
        }
        for (Song s : parseSongs(xml)) {
            String synced = toLrc(s);
            String plain = synced == null && s.lyricsType == TYPE_PLAIN ? decode(s.lyricsData) : null;
            out.add(new Candidate(LyricsSource.PETIT, s.title, s.artist, s.album,
                    s.durationMs > 0 ? Math.round(s.durationMs / 1000.0) : 0L, synced, plain));
        }
        return out;
    }

    /** 点数がいちばん高い候補。同じ点で別の曲が並んだら、取り違えを避けて採用しない。 */
    static Song pick(List<Song> songs, String title, String artist, long wantMs) {
        Song best = null;
        int bestScore = -1;
        boolean ambiguous = false;
        for (Song s : songs) {
            int sc = Match.score(title, artist, wantMs, s.title, s.artist, s.durationMs);
            if (sc < 0) {
                continue;
            }
            if (sc > bestScore) {
                best = s;
                bestScore = sc;
                ambiguous = false;
            } else if (sc == bestScore && !sameSong(best, s)) {
                ambiguous = true;
            }
        }
        return ambiguous ? null : best;
    }

    private static boolean sameSong(Song x, Song y) {
        return Match.norm(x.title).equals(Match.norm(y.title))
                && Match.norm(x.artist).equals(Match.norm(y.artist));
    }

    /** 単語同期（wsy）なら行単位の LRC に。それ以外は null。 */
    static String toLrc(Song s) {
        if (s == null) {
            return null;
        }
        String text = decode(s.lyricsData);
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.contains("<wsy") || (s.lyricsType == TYPE_WORD_SYNC && trimmed.startsWith("<"))) {
            String lrc = XmlLyrics.wsyToLrc(trimmed);
            return lrc != null && Lrc.hasTimedText(lrc) ? lrc : null;
        }
        // まれに LRC がそのまま入っている
        return Lrc.hasTimedText(trimmed) ? trimmed : null;
    }

    static String decode(String b64) {
        if (b64 == null || b64.trim().isEmpty()) {
            return null;
        }
        try {
            return new String(Base64.getMimeDecoder().decode(b64.trim()), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static List<Song> parseSongs(String xml) {
        List<Song> out = new ArrayList<>();
        Document d = XmlLyrics.parse(xml);
        if (d == null) {
            return out;
        }
        for (Element e : XmlLyrics.elements(d, "song")) {
            long dur = XmlLyrics.parseLong(XmlLyrics.childText(e, "duration"));
            long type = XmlLyrics.parseLong(XmlLyrics.childText(e, "lyricsType"));
            out.add(new Song(
                    XmlLyrics.childText(e, "lyricsId"),
                    XmlLyrics.childText(e, "title"),
                    XmlLyrics.childText(e, "artist"),
                    XmlLyrics.childText(e, "album"),
                    Math.max(0L, dur),
                    (int) type,
                    XmlLyrics.childText(e, "lyricsData")));
        }
        return out;
    }

    private String searchRaw(String title, String artist, int maxCount) {
        Map<String, String> form = base();
        form.put("key_title", title);
        if (artist != null && !artist.isEmpty()) {
            form.put("key_artist", artist);
        }
        form.put("lyricsType", Integer.toString(TYPE_WORD_SYNC));
        form.put("maxCount", Integer.toString(maxCount));
        return Net.postForm(URL, form, "application/xml, text/xml, */*", TIMEOUT_MS);
    }

    private String byIdRaw(String lyricsId) {
        Map<String, String> form = base();
        form.put("key_lyricsId", lyricsId);
        form.put("lyricsType", Integer.toString(TYPE_WORD_SYNC));
        form.put("maxCount", "1");
        return Net.postForm(URL, form, "application/xml, text/xml, */*", TIMEOUT_MS);
    }

    private Map<String, String> base() {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("clientAppId", clientAppId);
        form.put("terminalType", TERMINAL_TYPE);
        return form;
    }
}
