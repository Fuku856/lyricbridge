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
