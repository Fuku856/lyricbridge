package com.lyricbridge.app;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 「同じ曲か」の判定。全ソース共通。
 *
 * 照合の考え方は MusicBeatSP（Kdroidwin/MusicBeatSP, GPLv3）の PetitLyrics.kt を参考にした:
 * NFKC で表記ゆれをそろえ、括弧の注記（(TV size) や 中国語の訳など）は外して比べる。
 * アーティストは feat. や 、 で分けて、1 人でも重なれば同じとみなす。
 */
public final class Match {

    /** 曲名が完全一致のときに許す長さの差 */
    static final long EXACT_TOLERANCE_MS = 15_000L;
    /** 括弧を外して一致したときに許す長さの差（別バージョンの取り違えを防ぐため厳しめ） */
    static final long LOOSE_TOLERANCE_MS = 5_000L;
    /** アーティストの表記が違うときに、同じ曲とみなす長さの差 */
    static final long ALIAS_TOLERANCE_MS = 2_000L;

    private static final Pattern BRACKETS =
            Pattern.compile("[(\\[【〔《〈][^(\\[【〔《〈)\\]】〕》〉]*[)\\]】〕》〉]");
    private static final Pattern ARTIST_SPLIT =
            Pattern.compile("[,、&/・×＆]|\\s+(?i:feat|ft|featuring|with|cv|vs)\\.?\\s+|\\s*(?i:feat|ft)\\.\\s*");
    private static final Set<String> PLACEHOLDER_ARTISTS = new HashSet<>(Arrays.asList(
            "", "unknown", "unknownartist", "variousartists", "na", "none", "null", "曲", "song", "video", "動画"));

    private Match() {
    }

    /** NFKC + 小文字 + 文字と数字だけ。「ー」は文字として残る。 */
    public static String norm(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(n.length());
        for (int k = 0; k < n.length(); k++) {
            char c = n.charAt(k);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 括弧で囲まれた注記を外す。「」『』は曲名の一部のことが多いので残す。 */
    public static String stripBrackets(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC);
        // 入れ子（"(《訳》TV动画片头曲)"）は内側から外す
        for (int k = 0; k < 4; k++) {
            String next = BRACKETS.matcher(n).replaceAll(" ");
            if (next.equals(n)) {
                break;
            }
            n = next;
        }
        return n.replaceAll("\\s+", " ").trim();
    }

    /** アーティスト名を一人ずつに分ける（正規化済み、重複と空は除く）。 */
    public static List<String> artists(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) {
            return out;
        }
        for (String part : ARTIST_SPLIT.split(stripBrackets(s))) {
            String k = norm(part);
            if (!PLACEHOLDER_ARTISTS.contains(k) && !out.contains(k)) {
                out.add(k);
            }
        }
        return out;
    }

    /** 先頭のアーティストだけ（"A feat. B" → "A"）。検索語を短くするのに使う。 */
    public static String primaryArtist(String s) {
        if (s == null) {
            return "";
        }
        String[] parts = ARTIST_SPLIT.split(stripBrackets(s));
        return parts.length == 0 ? "" : parts[0].trim();
    }

    static boolean artistOverlap(List<String> a, List<String> b) {
        for (String x : a) {
            for (String y : b) {
                if (x.equals(y)) {
                    return true;
                }
                // "ずっと真夜中でいいのに" と "ずっと真夜中でいいのに。" のような差は norm で消えるが、
                // 片方に肩書きが付く程度の差（"YOASOBI" と "YOASOBI Official"）は包含で拾う
                if (x.length() >= 3 && y.length() >= 3 && (x.contains(y) || y.contains(x))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 候補の点数。違う曲なら -1。
     *
     * @param wantMs 再生中の曲の長さ（不明なら 0）
     * @param candMs 候補の長さ（不明なら 0）
     */
    /**
     * アーティストの表記だけが違う同じ曲の点（Spitz / スピッツ、ハチ / 米津玄師）。
     * 曲名が完全に同じで、長さの差が 2 秒以内のときだけ。{@link #score} より低い点にする。
     * 長さが分からなければ -1。
     */
    public static int aliasScore(String wantTitle, long wantMs, String candTitle, long candMs) {
        String wt = norm(wantTitle);
        if (wt.isEmpty() || !wt.equals(norm(candTitle)) || wantMs <= 0 || candMs <= 0) {
            return -1;
        }
        long diff = Math.abs(wantMs - candMs);
        return diff > ALIAS_TOLERANCE_MS ? -1 : 50 + (int) Math.max(0, 15 - diff / 1000L);
    }

    /** 「アーティスト - 曲名」を [アーティスト, 曲名] に。その形でなければ null。 */
    public static String[] splitArtistTitle(String query) {
        if (query == null) {
            return null;
        }
        for (String dash : new String[]{" - ", " – ", " — "}) {
            int at = query.indexOf(dash);
            if (at > 0) {
                String artist = query.substring(0, at).trim();
                String title = query.substring(at + dash.length()).trim();
                if (!artist.isEmpty() && !title.isEmpty()) {
                    return new String[]{artist, title};
                }
            }
        }
        return null;
    }

    public static int score(String wantTitle, String wantArtist, long wantMs,
                            String candTitle, String candArtist, long candMs) {
        String wt = norm(wantTitle);
        String ct = norm(candTitle);
        if (wt.isEmpty() || ct.isEmpty()) {
            return -1;
        }
        boolean exact = wt.equals(ct);
        boolean loose = false;
        if (!exact) {
            String wl = norm(stripBrackets(wantTitle));
            String cl = norm(stripBrackets(candTitle));
            loose = !wl.isEmpty() && wl.equals(cl);
        }
        if (!exact && !loose) {
            return -1;
        }

        List<String> wa = artists(wantArtist);
        List<String> ca = artists(candArtist);
        boolean artistKnown = !wa.isEmpty() && !ca.isEmpty();
        boolean artistMatch = artistKnown && artistOverlap(wa, ca);
        if (artistKnown && !artistMatch) {
            return -1;
        }

        boolean durKnown = wantMs > 0 && candMs > 0;
        long diff = durKnown ? Math.abs(wantMs - candMs) : Long.MAX_VALUE;
        if (exact) {
            // 長さが分かっていて大きく違うなら TV サイズや別バージョン。タイミングが合わない
            if (durKnown && diff > EXACT_TOLERANCE_MS) {
                return -1;
            }
            if (!artistMatch && !durKnown) {
                return -1;
            }
        } else {
            if (!artistMatch || !durKnown || diff > LOOSE_TOLERANCE_MS) {
                return -1;
            }
        }

        int score = exact ? 100 : 80;
        if (artistMatch) {
            score += 20;
        }
        if (durKnown) {
            score += 10;
            // 近いほど高く（最大 +15）
            score += (int) Math.max(0, 15 - diff / 1000L);
        }
        return score;
    }
}
