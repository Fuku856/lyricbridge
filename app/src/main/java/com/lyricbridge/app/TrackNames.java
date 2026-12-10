package com.lyricbridge.app;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 曲名とアーティスト名の表記ゆれを吸収する。長さの照合は呼び出し側で別に行う。 */
final class TrackNames {

    private static final Pattern ARTIST_SEPARATOR = Pattern.compile(
            "\\s*[,、，;；/／&＆×]\\s*|\\s+(?:x|vs\\.?|feat\\.?|ft\\.?|featuring)\\s+", Pattern.CASE_INSENSITIVE);
    /** 検索語に使う代表アーティストの区切り。AC/DC や Simon & Garfunkel は分けない。 */
    private static final Pattern GUEST_SEPARATOR = Pattern.compile(
            "\\s*[,、，;；×]\\s*|\\s+(?:feat\\.?|ft\\.?|featuring)\\s+", Pattern.CASE_INSENSITIVE);

    private static final String EDITION =
            "remaster(?:ed)?|bonus track|mono|stereo|single version|album version|radio edit";
    private static final String NOTE =
            "feat|ft|featuring|prod|official|music video|lyric video|mv|explicit|" + EDITION;
    private static final Pattern BRACKET = Pattern.compile(
            "\\s*[(\\[（［【](?:with\\b|(?:[^)\\]）］】]*\\b)?(?:" + NOTE + ")\\b)[^)\\]）］】]*[)\\]）］】]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DASH = Pattern.compile(
            "\\s+[-–—]\\s+(?:[^-–—]*\\b)?(?:" + EDITION + ")\\b.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern GUEST_TAIL = Pattern.compile(
            "\\s+(?:feat|ft|featuring)\\b\\.?\\s*\\S.*$", Pattern.CASE_INSENSITIVE);

    private TrackNames() {
    }

    /** 比べられる形にそろえる: 全角・半角を統一し、小文字の文字と数字だけ残す。 */
    static String norm(String s) {
        if (s == null) {
            return "";
        }
        String low = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(low.length());
        low.codePoints().filter(Character::isLetterOrDigit).forEach(sb::appendCodePoint);
        return sb.toString();
    }

    /** 「(feat. …)」「- 2011 Remaster」のような付記を外した曲名。 */
    static String cleanTitle(String title) {
        if (title == null) {
            return "";
        }
        String t = BRACKET.matcher(title).replaceAll("");
        t = DASH.matcher(t).replaceAll("");
        t = GUEST_TAIL.matcher(t).replaceAll("").trim();
        return norm(t).isEmpty() ? title.trim() : t;
    }

    /** 「Ado, 初音ミク」→「Ado」。 */
    static String primaryArtist(String artist) {
        if (artist == null) {
            return "";
        }
        for (String p : GUEST_SEPARATOR.split(artist)) {
            if (!norm(p).isEmpty()) {
                return p.trim();
            }
        }
        return artist.trim();
    }

    /** 一方がもう一方を含むか。短い名前は偶然含まれやすいので、完全一致だけを認める。 */
    private static boolean similar(String a, String b) {
        String x = norm(a);
        String y = norm(b);
        if (x.isEmpty() || y.isEmpty()) {
            return false;
        }
        if (x.equals(y)) {
            return true;
        }
        return x.length() >= 4 && y.length() >= 4 && (x.contains(y) || y.contains(x));
    }

    static boolean titleMatches(String a, String b) {
        return similar(a, b) || sameTitle(a, b);
    }

    /** 付記と表記ゆれを除いて同じ曲名か。一部だけの一致は認めない。 */
    static boolean sameTitle(String a, String b) {
        String x = norm(cleanTitle(a));
        return !x.isEmpty() && x.equals(norm(cleanTitle(b)));
    }

    /** 連名のときは、ひとりでも一致すればよい。 */
    static boolean artistMatches(String a, String b) {
        if (similar(a, b)) {
            return true;
        }
        List<String> left = artists(a);
        left.retainAll(artists(b));
        return !left.isEmpty();
    }

    private static List<String> artists(String s) {
        List<String> out = new ArrayList<>();
        if (s != null) {
            for (String p : ARTIST_SEPARATOR.split(s)) {
                String n = norm(p);
                if (!n.isEmpty()) {
                    out.add(n);
                }
            }
        }
        return out;
    }
}
