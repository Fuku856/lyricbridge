package com.lyricbridge.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 新しく足した歌詞ソース（プチリリ・KuGou・LyricsPlus・Unison）共通の HTTP。
 * 失敗したときは null を返し、例外は投げない。
 *
 * 「無い」と「通信できず分からない」を {@link Lookup} で区別できるよう、
 * {@link #begin} から {@link #end} までの間にリクエストが失敗したか（つながらない・5xx・429）を
 * スレッドごとに覚えておく。取り消し札があれば、取り消し後はリクエストを送らない。
 */
public final class Net {

    static final String UA = "LyricBridge/" + BuildConfig.VERSION_NAME + " (Android; +https://github.com/Fuku856/lyricbridge)";
    private static final int DEFAULT_TIMEOUT_MS = 8000;

    private static final class Call {
        final FetchToken token;
        boolean failed;

        Call(FetchToken token) {
            this.token = token;
        }
    }

    private static final ThreadLocal<Call> CALL = new ThreadLocal<>();

    /** 応答。つながらなかったときは code = -1。本文は 2xx のときだけ入る。 */
    static final class Reply {
        final int code;
        final String body;

        Reply(int code, String body) {
            this.code = code;
            this.body = body;
        }

        boolean ok() {
            return code >= 200 && code < 300 && body != null;
        }
    }

    private static final Reply NO_REPLY = new Reply(-1, null);

    private Net() {
    }

    /** 1 回の取得・検索の始まり。token は null でよい。 */
    static void begin(FetchToken token) {
        CALL.set(new Call(token));
    }

    static void end() {
        CALL.remove();
    }

    /** begin 以降に失敗したリクエストがあったか、取り消されたか。 */
    static boolean failed() {
        Call c = CALL.get();
        return c != null && (c.failed || (c.token != null && c.token.isCancelled()));
    }

    /** 自動取得の結果。見つからず、途中で通信に失敗していたら ERROR（あとで探し直す）。 */
    static Lookup lookup(String raw) {
        if (raw != null && !raw.trim().isEmpty()) {
            return Lookup.of(raw);
        }
        return failed() ? Lookup.ERROR : Lookup.NOT_FOUND;
    }

    /** 手動検索の結果。1 件も無く、通信に失敗していたら例外にして「通信できなかった」と出す。 */
    static List<Candidate> results(List<Candidate> list) throws IOException {
        if (list.isEmpty() && failed()) {
            throw new IOException("request failed");
        }
        return list;
    }

    /** 相手は答えたが、使えない答えだった（ID の拒否など）。通信の失敗と同じく ERROR にする */
    static void fail() {
        markFailed();
    }

    private static void markFailed() {
        Call c = CALL.get();
        if (c != null) {
            c.failed = true;
        }
    }

    private static boolean cancelled() {
        Call c = CALL.get();
        return c != null && c.token != null && c.token.isCancelled();
    }

    public static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public static String get(String url) {
        return request(url, null, "application/json", DEFAULT_TIMEOUT_MS).body;
    }

    public static String get(String url, int timeoutMs) {
        return request(url, null, "application/json", timeoutMs).body;
    }

    /** 状態コードも要るとき（「無い」と「落ちている」を見分ける）。 */
    static Reply getReply(String url, int timeoutMs) {
        return request(url, null, "application/json", timeoutMs);
    }

    /** application/x-www-form-urlencoded で POST する。 */
    public static String postForm(String url, Map<String, String> form, String accept, int timeoutMs) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        return request(url, sb.toString(), accept, timeoutMs).body;
    }

    private static Reply request(String spec, String formBody, String accept, int timeoutMs) {
        if (cancelled()) {
            return NO_REPLY;
        }
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(spec).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", accept);
            c.setRequestProperty("Accept-Encoding", "gzip");
            if (formBody != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
                byte[] body = formBody.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body);
                }
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) {
                if (code >= 500 || code == 429) {
                    markFailed(); // 相手側の不調。曲が無いとは言えない
                }
                // 本文を読み切って閉じれば、エラーの応答のあとも接続を使い回せる
                drain(c.getErrorStream());
                return new Reply(code, null);
            }
            return new Reply(code, readAll(c, c.getInputStream()));
        } catch (Exception e) {
            markFailed();
            // 途中で失敗した接続は使い回さない
            if (c != null) {
                c.disconnect();
            }
            return NO_REPLY;
        }
        // 成功したときは disconnect しない。応答を最後まで読んで閉じておけば、
        // 同じサーバーへの次のリクエスト（KuGou は 1 曲で 3〜8 回）で接続を使い回せる
    }

    private static String readAll(HttpURLConnection c, InputStream raw) throws IOException {
        if (raw == null) {
            return "";
        }
        try (InputStream in = "gzip".equalsIgnoreCase(c.getContentEncoding()) ? new GZIPInputStream(raw) : raw) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void drain(InputStream in) {
        if (in == null) {
            return;
        }
        try (InputStream s = in) {
            byte[] buf = new byte[8192];
            while (s.read(buf) != -1) {
                // 捨てる
            }
        } catch (IOException ignored) {
            // 読めなければその接続は使い回されないだけ
        }
    }
}
