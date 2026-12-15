package com.lyricbridge.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Разбор LRC: "[00:12.34] текст" -> список строк с временем в миллисекундах. */
public final class Lrc {

    public static final class Line {
        public final long timeMs;
        public final String text;

        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    // [mm:ss], [mm:ss.xx], [mm:ss.xxx], [mm:ss:xx]
    private static final Pattern TIME =
            Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");

    /** 単語ごとの時刻 <mm:ss.xx>（拡張 LRC）。行単位でしか表示しないので使わない。 */
    private static final Pattern WORD_TIME = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>\\s?");
    private static final Pattern OFFSET =
            Pattern.compile("\\[offset:\\s*([+-]?\\d{1,7})\\s*\\]", Pattern.CASE_INSENSITIVE);

    private Lrc() {
    }

    /**
     * 単語ごとの時刻を外し、[offset:] を行の時刻に反映する。
     * offset は正の値で歌詞が早くなる。二重に効かないようタグ自体は消す。
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = WORD_TIME.matcher(raw).replaceAll("");
        Matcher m = OFFSET.matcher(s);
        if (!m.find()) {
            return s;
        }
        long offset = Long.parseLong(m.group(1));
        return shift(m.replaceAll(""), -offset);
    }

    public static List<Line> parse(String raw) {
        List<Line> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String row : raw.split("\n")) {
            Matcher m = TIME.matcher(row);
            List<Long> times = new ArrayList<>();
            int tail = 0;
            while (m.find()) {
                times.add(toMs(m.group(1), m.group(2), m.group(3)));
                tail = m.end();
            }
            if (times.isEmpty()) {
                continue;
            }
            String text = row.substring(Math.min(tail, row.length())).trim();
            if (text.isEmpty()) {
                continue;
            }
            for (long t : times) {
                out.add(new Line(t, text));
            }
        }
        out.sort(Comparator.comparingLong(a -> a.timeMs));
        return out;
    }

    /**
     * Сдвигает все таймкоды LRC на offsetMs (положительное значение — текст позже).
     * Сдвигаем сам текст, а не позицию: SystemUI сам синхронизирует LYRICS_WHOLE
     * с позицией из PlaybackState, и сдвиг позиции сломал бы ползунок.
     * Время меньше нуля прижимается к нулю.
     */
    public static String shift(String raw, long offsetMs) {
        if (raw == null || offsetMs == 0) {
            return raw;
        }
        Matcher m = TIME.matcher(raw);
        StringBuffer sb = new StringBuffer(raw.length() + 16);
        while (m.find()) {
            long t = toMs(m.group(1), m.group(2), m.group(3)) + offsetMs;
            m.appendReplacement(sb, Matcher.quoteReplacement(format(Math.max(0L, t))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Текст без таймкодов и служебных тегов — для предпросмотра. */
    public static String plain(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Line l : parse(normalize(raw))) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(l.text);
        }
        return sb.toString();
    }

    private static long toMs(String min, String sec, String frac) {
        long ms = 0;
        if (frac != null) {
            if (frac.length() == 1) {
                ms = Long.parseLong(frac) * 100;
            } else if (frac.length() == 2) {
                ms = Long.parseLong(frac) * 10;
            } else {
                ms = Long.parseLong(frac.substring(0, 3));
            }
        }
        return Long.parseLong(min) * 60000L + Long.parseLong(sec) * 1000L + ms;
    }

    /** 曲名も歌手名も無いときに、歌詞の代わりに送る文字。 */
    static final String NO_NAME_LINE = "\u266A";

    /**
     * 行の文字として使えるようにする。曲名に [2:30] のような時刻に見える部分があると、
     * その行は時刻だけの空行として読まれて消えるので、かっこを丸かっこに替える。
     */
    static String lineText(String s) {
        if (s == null) {
            return "";
        }
        Matcher m = TIME.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            String tag = m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    "(" + tag.substring(1, tag.length() - 1) + ")"));
        }
        m.appendTail(sb);
        return sb.toString().replace('\n', ' ').replace('\r', ' ').trim();
    }

    /**
     * 歌詞を出さないときに送る 1 行（0 秒）。曲名、なければ歌手名、どちらもなければ ♪。
     * 空の歌詞を送ると、SystemUI が前の曲の歌詞を出したままにすることがあるので、必ず 1 行にする。
     */
    public static String titleLine(String title, String artist) {
        String text = lineText(title);
        if (text.isEmpty()) {
            text = lineText(artist);
        }
        if (text.isEmpty()) {
            text = NO_NAME_LINE;
        }
        return format(0) + text;
    }

    /** 最初の歌詞行を出し始める時刻。0 秒の位置は曲名に使う。 */
    static final long INTRO_LINE_MS = 500;

    /**
     * 先頭に曲名の行を足す。最初の歌詞行が 0 秒より後なら、
     * 0 秒に曲名、0.5 秒に最初の歌詞行を置き、元の位置のその行は消す（同じ行を 2 度出さない）。
     *
     * ColorOS は行番号 0 の位置に歌詞ではなく曲の情報を出す。最初の行を前に寄せておくと、
     * 前奏の間もロック画面に歌詞が見える。最初の行より前にある空行（間奏の印）は、
     * 寄せた行をすぐ消してしまうので取り除く。
     * 最初の行がもともと 0.5 秒以内ならその行は動かさない。0 秒に行がある、曲名が無い、
     * 歌詞の行が無いときは raw をそのまま返す。
     */
    public static String withTitleHeader(String raw, String title) {
        List<Line> parsed = parse(raw);
        String head = lineText(title);
        if (parsed.isEmpty() || parsed.get(0).timeMs <= 0 || head.isEmpty()) {
            return raw;
        }
        Line first = parsed.get(0);
        boolean move = first.timeMs > INTRO_LINE_MS;
        StringBuilder sb = new StringBuilder(raw.length() + head.length() + 32);
        sb.append(format(0)).append(head).append('\n');
        if (move) {
            sb.append(format(INTRO_LINE_MS)).append(first.text).append('\n');
        }
        boolean removed = !move;
        String[] rows = raw.split("\n", -1);
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            Matcher m = TIME.matcher(row);
            List<String> tags = new ArrayList<>();
            List<Long> times = new ArrayList<>();
            int tail = 0;
            while (m.find()) {
                tags.add(m.group());
                times.add(toMs(m.group(1), m.group(2), m.group(3)));
                tail = m.end();
            }
            String out = row;
            if (!times.isEmpty()) {
                String rest = row.substring(Math.min(tail, row.length()));
                String text = rest.trim();
                if (text.isEmpty()) {
                    boolean beforeFirst = true;
                    for (long t : times) {
                        beforeFirst &= t < first.timeMs;
                    }
                    if (beforeFirst) {
                        continue;
                    }
                } else if (!removed && text.equals(first.text) && times.contains(first.timeMs)) {
                    removed = true;
                    int at = times.indexOf(first.timeMs);
                    tags.remove(at);
                    if (tags.isEmpty()) {
                        continue;
                    }
                    out = String.join("", tags) + rest;
                }
            }
            sb.append(out);
            if (r < rows.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    /** (時刻, 行) の並びから LRC を作る。時刻順に並べ直す。行が無ければ null。 */
    public static String build(List<Line> lines) {
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        List<Line> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingLong(a -> a.timeMs));
        StringBuilder sb = new StringBuilder();
        for (Line l : sorted) {
            sb.append(format(Math.max(0L, l.timeMs))).append(l.text).append('\n');
        }
        return sb.toString();
    }

    /** ヘッダタグ（[by:名前] など）の値。無ければ null。 */
    public static String tag(String raw, String key) {
        if (raw == null) {
            return null;
        }
        Matcher m = Pattern.compile("^\\[" + Pattern.quote(key) + ":([^\\]]*)\\]\\s*$", Pattern.MULTILINE).matcher(raw);
        return m.find() ? m.group(1).trim() : null;
    }

    // 「作詞：〇〇」「Composer: 〇〇」のようなクレジット行。本文のコロンを消さないよう、ラベルは決め打ち
    private static final String CREDIT_LABEL = "(?:作词|作詞|作曲|编曲|編曲|词|詞|曲|填词|原唱|演唱|歌手|唄|"
            + "制作人|製作人|制作|製作|监制|監製|出品|发行|發行|出品人|统筹|策划|"
            + "混音|混缩|母带|母帶|录音|錄音|和声|和聲|合声|吉他|贝斯|貝斯|鼓|键盘|鍵盤|钢琴|鋼琴|弦乐|弦樂|"
            + "OP|SP|ISRC|"
            // 英語は "Strings Arrange" "Recording Engineer" のように前に 2 語まで付く
            + "(?:[a-z]+[ .]){0,2}(?:lyrics?|lyricist|words|music|composer|composed by|composition|"
            + "arranger|arrange|arranged by|arrangement|producer|produced by|director|directed by|"
            + "vocals?|mix(?:ing|ed by)?|master(?:ing|ed by)?|recording|recorded by|engineer|programming|"
            + "guitars?|bass|drums|piano|keyboards?|strings|chorus|conductor|performed by))";
    private static final Pattern CREDIT = Pattern.compile(
            "^" + CREDIT_LABEL + "(?:\\s*[/&、,，]\\s*" + CREDIT_LABEL + ")*\\s*[:：]\\s*\\S.*$",
            Pattern.CASE_INSENSITIVE);
    private static final int CREDIT_HEAD = 12;
    private static final int CREDIT_TAIL = 5;
    private static final long FLASH_MS = 400;

    /**
     * 中国系のソース（KuGou / QQ）は、本文の前後に「曲名 - アーティスト」の見出しや
     * 「作词：〇〇」のクレジットを時刻付きで入れてくる。ロック画面に出ると邪魔なので消す。
     * 先頭 12 行と末尾 5 行だけを見る（本文中のコロンは消さない）。
     */
    public static String stripCredits(String raw, String title, String artist) {
        if (raw == null) {
            return null;
        }
        String[] rows = raw.replace("\r\n", "\n").split("\n", -1);
        // 時刻付きで本文のある行の位置
        List<Integer> timed = new ArrayList<>();
        for (int k = 0; k < rows.length; k++) {
            if (!textOf(rows[k]).isEmpty() && TIME.matcher(rows[k]).lookingAt()) {
                timed.add(k);
            }
        }
        boolean[] drop = new boolean[rows.length];
        String wantTitle = Match.norm(Match.stripBrackets(title));
        for (int n = 0; n < timed.size(); n++) {
            boolean head = n < CREDIT_HEAD;
            boolean tail = n >= timed.size() - CREDIT_TAIL;
            if (!head && !tail) {
                continue;
            }
            String text = textOf(rows[timed.get(n)]);
            if (CREDIT.matcher(text).matches()) {
                drop[timed.get(n)] = true;
            } else if (n < 3 && isTitleHeader(text, wantTitle, artist)) {
                drop[timed.get(n)] = true;
            }
        }
        // 先頭の数行で、次の行まで 0.4 秒もないものはクレジットの切れ端（読めないので消す）
        List<Integer> kept = new ArrayList<>();
        for (int k : timed) {
            if (!drop[k]) {
                kept.add(k);
            }
        }
        for (int n = 0; n < kept.size() - 1 && n < 3; n++) {
            long gap = timeOf(rows[kept.get(n + 1)]) - timeOf(rows[kept.get(n)]);
            // 同じ時刻（原文と訳を並べた LRC）は切れ端ではない
            if (gap > 0 && gap < FLASH_MS) {
                drop[kept.get(n)] = true;
            }
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int k = 0; k < rows.length; k++) {
            if (drop[k]) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(rows[k]);
        }
        return sb.toString();
    }

    /** "イチジク煙 - ずっと真夜中でいいのに。 (訳)" のような見出し行か。 */
    private static boolean isTitleHeader(String text, String wantTitle, String artist) {
        if (wantTitle.isEmpty()) {
            return false;
        }
        // "曲名 - アーティスト" / "アーティスト - 曲名"。アーティストの表記は中国語のこともあるので問わない
        for (String dash : new String[]{" - ", " – ", " — "}) {
            int at = text.indexOf(dash);
            if (at > 0) {
                String left = Match.norm(Match.stripBrackets(text.substring(0, at)));
                String right = Match.norm(Match.stripBrackets(text.substring(at + dash.length())));
                if (left.equals(wantTitle) || right.equals(wantTitle)) {
                    return true;
                }
            }
        }
        if (!text.contains("-")) {
            return false;
        }
        String t = Match.norm(Match.stripBrackets(text));
        if (!t.contains(wantTitle)) {
            return false;
        }
        String a = Match.norm(Match.primaryArtist(artist));
        return a.isEmpty() || t.contains(a);
    }

    private static long timeOf(String row) {
        Matcher m = TIME.matcher(row);
        return m.lookingAt() ? toMs(m.group(1), m.group(2), m.group(3)) : -1;
    }

    private static String textOf(String row) {
        Matcher m = TIME.matcher(row);
        int tail = 0;
        while (m.find()) {
            if (m.start() != tail) {
                break;
            }
            tail = m.end();
        }
        return tail == 0 ? "" : row.substring(tail).trim();
    }

    /** 時刻付きの本文が 1 行でもあるか。 */
    public static boolean hasTimedText(String raw) {
        return !parse(raw).isEmpty();
    }

    /** 途中で終わっているとみなす判定は、これ以上の長さの曲だけにする（短い曲は前奏や後奏の比率が大きい）。 */
    static final long PARTIAL_MIN_SONG_SEC = 120;
    /** 最後の歌詞の行がこの割合より前なら、途中で終わっている（後奏が曲の半分を超える曲はまずない）。 */
    static final double PARTIAL_END_RATIO = 0.5;
    /** 時刻なしの歌詞と行の数を比べるのは、時刻なしの歌詞がこれ以上の行数のときだけ。 */
    static final int PARTIAL_MIN_PLAIN_LINES = 8;
    /** 同期歌詞の行の数が、時刻なしの歌詞のこの割合に満たなければ、途中までしか同期していない。 */
    static final double PARTIAL_LINE_RATIO = 0.6;

    /** 歌詞として数える行か。「♪」や「…」だけの行（間奏の印）は数えない。 */
    static boolean isLyricText(String text) {
        if (text == null) {
            return false;
        }
        for (int k = 0; k < text.length(); k++) {
            if (Character.isLetterOrDigit(text.charAt(k))) {
                return true;
            }
        }
        return false;
    }

    /** 時刻付きの歌詞の行の数。1 行に時刻が複数あれば、時刻の数だけ数える（繰り返すサビ）。 */
    static int lyricLineCount(String raw) {
        int n = 0;
        for (Line l : parse(raw)) {
            if (isLyricText(l.text)) {
                n++;
            }
        }
        return n;
    }

    /** 最後の歌詞の行の時刻。歌詞の行がなければ -1。 */
    static long lastLyricMs(String raw) {
        long last = -1;
        for (Line l : parse(raw)) {
            if (isLyricText(l.text)) {
                last = Math.max(last, l.timeMs);
            }
        }
        return last;
    }

    /**
     * 曲の途中で終わっている同期歌詞か（投稿者が前半だけ同期を付けたものなど）。
     * 曲の長さが分かり、{@link #PARTIAL_MIN_SONG_SEC} 秒以上の曲だけ判定する。
     * 最後の歌詞の行が曲の前半にあるなら途中で終わっている（2 分以上の曲なので、そのあと 1 分以上続く）。
     */
    public static boolean endsEarly(String raw, long durationSec) {
        if (durationSec < PARTIAL_MIN_SONG_SEC) {
            return false;
        }
        long last = lastLyricMs(raw);
        long durMs = durationSec * 1000L;
        return last >= 0 && last < durMs * PARTIAL_END_RATIO;
    }

    /**
     * 同じ投稿の時刻なしの歌詞より、同期歌詞の行がずっと少ないか。
     * 全文の時刻なし歌詞に、前半だけ時刻を付けた投稿を見分ける。
     */
    static boolean fewerLinesThanPlain(String synced, String plain) {
        if (plain == null) {
            return false;
        }
        int plainLines = 0;
        for (String row : plain.split("\n")) {
            if (isLyricText(row)) {
                plainLines++;
            }
        }
        return plainLines >= PARTIAL_MIN_PLAIN_LINES
                && lyricLineCount(synced) < plainLines * PARTIAL_LINE_RATIO;
    }

    /** 途中までしかない同期歌詞か。plain は同じ投稿の時刻なしの歌詞（無ければ null）。 */
    public static boolean looksPartial(String synced, String plain, long durationSec) {
        return endsEarly(synced, durationSec) || fewerLinesThanPlain(synced, plain);
    }

    /** [mm:ss.xx] — тот же вид, что у lrclib. */
    static String format(long ms) {
        long min = ms / 60000L;
        long sec = (ms / 1000L) % 60L;
        long cs = (ms % 1000L) / 10L;
        return String.format(java.util.Locale.ROOT, "[%02d:%02d.%02d]", min, sec, cs);
    }

    /** Индекс последней строки, начавшейся до posMs. -1 если ещё рано. */
    public static int indexAt(List<Line> lines, long posMs) {
        if (lines == null || lines.isEmpty()) {
            return -1;
        }
        int lo = 0;
        int hi = lines.size() - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= posMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }
}
