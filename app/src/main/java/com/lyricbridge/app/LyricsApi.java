package com.lyricbridge.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Клиент lrclib.net - открытая база синхронизированных текстов.
 *
 * Порядок поиска:
 *   1. /api/get  - точное совпадение (самый надёжный, есть проверка длительности)
 *   2. /api/search?track_name=&artist_name= - мягкий поиск по полям
 *   3. /api/search?q=<исполнитель> <название> - свободный поиск
 *   4. /api/search?q=<название> - только название
 * Для шагов 2-4 берём название без пометок (feat., Remastered) и первого исполнителя.
 *
 * Из результатов выбирается тот, у которого есть syncedLyrics и длительность
 * ближе всего к реальной - иначе можно подставить текст другого трека.
 */
public final class LyricsApi {

    private static final int TIMEOUT_MS = 8000;
    private static final String UA = "LyricBridge/1.0 (Android)";

    private LyricsApi() {
    }

    /** HTTP の応答。 */
    static final class Reply {
        final int code;
        final String body;

        Reply(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    /** 通信部分。テストでは差し替える。 */
    interface Http {
        Reply get(String url) throws IOException;
    }

    static Lookup fetch(String artist, String title, long durationSec, FetchToken token) {
        return fetch(LyricsApi::request, artist, title, durationSec, token);
    }

    static Lookup fetch(Http http, String artist, String title, long durationSec, FetchToken token) {
        if (title == null || title.trim().isEmpty()) {
            return Lookup.NOT_FOUND;
        }
        String a = artist == null ? "" : artist.trim();
        String t = title.trim();
        String a1 = TrackNames.primaryArtist(a);
        String t1 = TrackNames.cleanTitle(t);

        // 途中までしかない歌詞。全部そろった歌詞がどこにも無かったときに使う
        String partial = null;
        try {
            // 1. точное совпадение
            StringBuilder exact = new StringBuilder("https://lrclib.net/api/get?track_name=").append(enc(t));
            if (!a.isEmpty()) {
                exact.append("&artist_name=").append(enc(a));
            }
            if (durationSec > 0) {
                exact.append("&duration=").append(durationSec);
            }
            String body = get(http, exact.toString());
            if (body != null) {
                String synced = jsonString(body, "syncedLyrics");
                if (synced != null && !synced.trim().isEmpty()) {
                    // /api/get は 1 件しか返さず、それが前半だけ同期した投稿のことがある。
                    // そのときは検索で同じ曲のほかの投稿を探す
                    if (!Lrc.looksPartial(synced, jsonString(body, "plainLyrics"), durationSec)) {
                        return Lookup.of(synced);
                    }
                    partial = synced;
                } else if (jsonTrue(body, "instrumental")) {
                    return Lookup.NOT_FOUND; // 歌のない曲。ほかを探しても無い
                }
            }

            List<String> searches = new ArrayList<>();
            // 2. поиск по полям
            searches.add("https://lrclib.net/api/search?track_name=" + enc(t1)
                    + (a1.isEmpty() ? "" : "&artist_name=" + enc(a1)));
            // 3. свободный поиск по исполнителю и названию
            if (!a1.isEmpty()) {
                searches.add("https://lrclib.net/api/search?q=" + enc(a1 + " " + t1));
            }
            // 4. только название
            searches.add("https://lrclib.net/api/search?q=" + enc(t1));
            for (String url : searches) {
                if (token.isCancelled()) {
                    return Lookup.ERROR;
                }
                Choice best = choose(get(http, url), t, a, durationSec);
                if (best == null) {
                    continue;
                }
                if (!best.partial) {
                    return Lookup.of(best.synced);
                }
                if (partial == null || Lrc.lastLyricMs(best.synced) > Lrc.lastLyricMs(partial)) {
                    partial = best.synced;
                }
            }
            return partial != null ? Lookup.partial(partial) : Lookup.NOT_FOUND;
        } catch (IOException e) {
            // つながらないときに残りも試すと、タイムアウトを待つだけになる。
            // 途中までの歌詞が見つかっていれば、それを返す。全部そろった投稿が無いとは言えないので、
            // 探しきれなかったことも伝える（リポジトリは「調べ終えた」と記録しない）
            return partial != null ? Lookup.partialIncomplete(partial) : Lookup.ERROR;
        }
    }

    /** Ручной поиск: все варианты из lrclib по свободному запросу. */
    public static List<Candidate> search(String query) throws IOException {
        if (query == null || query.trim().isEmpty()) {
            return new ArrayList<>();
        }
        return parseCandidates(get(LyricsApi::request, "https://lrclib.net/api/search?q=" + enc(query.trim())));
    }

    /** 曲名とアーティストを分けて探す。「アーティスト 曲名」の自由検索より、目的の曲が上に来る。 */
    public static List<Candidate> searchFields(String title, String artist) throws IOException {
        if (title == null || title.trim().isEmpty()) {
            return new ArrayList<>();
        }
        String url = "https://lrclib.net/api/search?track_name=" + enc(title.trim())
                + (artist == null || artist.trim().isEmpty() ? "" : "&artist_name=" + enc(artist.trim()));
        return parseCandidates(get(LyricsApi::request, url));
    }

    static List<Candidate> parseCandidates(String body) {
        List<Candidate> out = new ArrayList<>();
        for (String o : splitObjects(body)) {
            double dur = jsonNumber(o, "duration");
            out.add(new Candidate(LyricsSource.LRCLIB,
                    jsonString(o, "trackName"),
                    jsonString(o, "artistName"),
                    jsonString(o, "albumName"),
                    dur > 0 ? Math.round(dur) : 0L,
                    jsonString(o, "syncedLyrics"),
                    jsonString(o, "plainLyrics")));
        }
        return out;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** @return 本文。見つからない（400 / 404）なら null。それ以外の失敗は IOException */
    private static String get(Http http, String url) throws IOException {
        Reply r = http.get(url);
        if (r.code >= 200 && r.code < 300) {
            return r.body;
        }
        if (r.code == 400 || r.code == 404) {
            return null;
        }
        throw new IOException("HTTP " + r.code);
    }

    /** 応答を最後まで読んで閉じ、disconnect はしない。次のリクエストで同じ接続を使い回せる。 */
    private static Reply request(String spec) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(spec).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        int code = c.getResponseCode();
        InputStream raw = code < 400 ? c.getInputStream() : c.getErrorStream();
        if (raw == null) {
            return new Reply(code, "");
        }
        try (InputStream in = "gzip".equalsIgnoreCase(c.getContentEncoding())
                ? new GZIPInputStream(raw) : raw) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new Reply(code, new String(bos.toByteArray(), "UTF-8"));
        }
    }

    /** Разбивает JSON-массив на отдельные объекты (с учётом строк и экранирования). */
    static List<String> splitObjects(String arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        int start = -1;
        for (int i = 0; i < arr.length(); i++) {
            char c = arr.charAt(i);
            if (inStr) {
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
            } else if (c == '{') {
                if (depth == 0) {
                    start = i;
                }
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    out.add(arr.substring(start, i + 1));
                    start = -1;
                }
            }
        }
        return out;
    }

    /**
     * Выбирает текст только у ТОЙ ЖЕ песни.
     *
     * Принимаем вариант, если совпало название (с точностью до пунктуации) ИЛИ
     * длительность отличается не больше чем на 3 секунды. Иначе - отказ.
     * Лучше показать "не найдено", чем слова другой песни: в базе полно
     * одноимённых треков и разных изданий.
     */
    static String pickBest(String body, String wantTitle, String wantArtist, long wantSec) {
        Choice c = choose(body, wantTitle, wantArtist, wantSec);
        return c == null ? null : c.synced;
    }

    /** 選んだ投稿。 */
    static final class Choice {
        final String synced;
        /** 途中までしかない（{@link Lrc#looksPartial}） */
        final boolean partial;

        Choice(String synced, boolean partial) {
            this.synced = synced;
            this.partial = partial;
        }
    }

    /**
     * {@link #pickBest} と同じ条件で選ぶ。全部そろった歌詞を、途中までしかない歌詞より先にする。
     * 前半だけ同期した投稿は、同じ曲で長さも合うので、そうしないと選ばれてしまう。
     * 途中までの歌詞しか無ければ、いちばん先まである投稿を返す。
     */
    static Choice choose(String body, String wantTitle, String wantArtist, long wantSec) {
        Choice complete = pickFrom(body, wantTitle, wantArtist, wantSec, false);
        return complete != null ? complete : pickFrom(body, wantTitle, wantArtist, wantSec, true);
    }

    private static Choice pickFrom(String body, String wantTitle, String wantArtist, long wantSec,
                                   boolean wantPartial) {
        List<String> objs = splitObjects(body);
        String best = null;
        long bestDiff = Long.MAX_VALUE;
        long bestEnd = -1;
        for (String o : objs) {
            String synced = jsonString(o, "syncedLyrics");
            if (synced == null || synced.trim().isEmpty()) {
                continue;
            }
            String trackName = jsonString(o, "trackName");
            String artistName = jsonString(o, "artistName");
            double dur = jsonNumber(o, "duration");
            // 曲の長さはプレイヤーの値で見る。分からなければ投稿の値
            long songSec = wantSec > 0 ? wantSec : (dur > 0 ? Math.round(dur) : 0L);
            if (Lrc.looksPartial(synced, jsonString(o, "plainLyrics"), songSec) != wantPartial) {
                continue;
            }

            boolean sameTitle = TrackNames.titleMatches(trackName, wantTitle);
            boolean sameArtist = wantArtist != null && !wantArtist.isEmpty()
                    && TrackNames.artistMatches(artistName, wantArtist);
            boolean sameLen = wantSec > 0 && dur > 0 && Math.abs(Math.round(dur) - wantSec) <= 5;

            // Строгое совпадение по трём параметрам: название + исполнитель +
            // длительность. Если плеер не сообщил длительность, проверяем
            // только название и исполнителя - иначе текст не нашёлся бы никогда.
            boolean durationOk = wantSec <= 0 || sameLen;
            if (!sameTitle || !sameArtist || !durationOk) {
                continue;
            }
            long diff = wantSec > 0 && dur > 0 ? Math.abs(Math.round(dur) - wantSec) : Long.MAX_VALUE - 1;
            // 途中までの歌詞どうしなら、先まであるほうを取る
            long end = wantPartial ? Lrc.lastLyricMs(synced) : 0L;
            if (best == null || end > bestEnd || (end == bestEnd && diff < bestDiff)) {
                bestDiff = diff;
                bestEnd = end;
                best = synced;
            }
        }
        return best == null ? null : new Choice(best, wantPartial);
    }

    static boolean jsonTrue(String json, String key) {
        return java.util.regex.Pattern.compile("\"" + key + "\"\\s*:\\s*true\\b").matcher(json).find();
    }

    static double jsonNumber(String json, String key) {
        String pat = "\"" + key + "\"";
        int k = json.indexOf(pat);
        if (k < 0) {
            return -1;
        }
        int colon = json.indexOf(':', k + pat.length());
        if (colon < 0) {
            return -1;
        }
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        int j = i;
        while (j < json.length()) {
            char c = json.charAt(j);
            if ((c >= '0' && c <= '9') || c == '.' || c == '-' || c == 'e' || c == 'E' || c == '+') {
                j++;
            } else {
                break;
            }
        }
        try {
            return Double.parseDouble(json.substring(i, j));
        } catch (Exception e) {
            return -1;
        }
    }

    /** Достаёт строковое поле из JSON без внешних зависимостей. */
    static String jsonString(String json, String key) {
        String pat = "\"" + key + "\"";
        int k = json.indexOf(pat);
        if (k < 0) {
            return null;
        }
        int colon = json.indexOf(':', k + pat.length());
        if (colon < 0) {
            return null;
        }
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        if (i >= json.length() || json.charAt(i) != '"') {
            return null;
        }
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char ch = json.charAt(i++);
            if (ch == '"') {
                return sb.toString();
            }
            if (ch == '\\' && i < json.length()) {
                char esc = json.charAt(i++);
                switch (esc) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'u':
                        if (i + 4 <= json.length()) {
                            try {
                                sb.append((char) Integer.parseInt(json.substring(i, i + 4), 16));
                            } catch (NumberFormatException ignored) {
                                sb.append('?');
                            }
                            i += 4;
                        }
                        break;
                    default:
                        sb.append(esc);
                }
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }
}
