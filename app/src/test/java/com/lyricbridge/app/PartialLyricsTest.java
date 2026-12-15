package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 途中までしか同期していない歌詞を見分けて、全部そろった歌詞を先に選ぶ。 */
public class PartialLyricsTest {

    /** lrclib にあった「茜」（225 秒）の投稿のうち、1:14 の ♪ で終わるもの。時刻なしの歌詞は 29 行ある */
    private static final String AKANE_HALF = "[00:15.63] 微睡む夕日の向こう側の\n"
            + "[00:23.61] 今眠る雲の揺らめきを\n"
            + "[00:31.59] 一房束ねた黒髪の\n"
            + "[00:39.59] 鼻先掠めるくるしさを\n"
            + "[00:51.83] 知るや君\n"
            + "[00:56.12] 貴方の喜びを聞かせて\n"
            + "[01:01.62] まぶたを震わせて\n"
            + "[01:05.11] 茜よその声を聞かせて\n"
            + "[01:09.60] からだを弛ませて\n"
            + "[01:14.52] ♪\n";

    private static String plainLines(int n) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < n; k++) {
            sb.append("line ").append(k).append('\n');
        }
        return sb.toString();
    }

    // ---- Lrc ----

    @Test
    public void lyricsEndingInTheFirstHalfEndEarly() {
        assertTrue(Lrc.endsEarly(AKANE_HALF, 225));
        // ♪ は歌詞の行に数えない
        assertEquals(69_600, Lrc.lastLyricMs(AKANE_HALF));
        assertEquals(9, Lrc.lyricLineCount(AKANE_HALF));
    }

    @Test
    public void lyricsReachingTheSecondHalfAreComplete() {
        assertFalse(Lrc.endsEarly("[00:15.00]a\n[03:22.39]b", 225));
        // 後奏が長い曲（歌が 2:10 で終わる 3:45 の曲）も、曲の後半まで歌詞があれば途中とはみなさない
        assertFalse(Lrc.endsEarly("[00:15.00]a\n[02:10.00]b", 225));
    }

    @Test
    public void shortOrUnknownSongsAreNotJudged() {
        assertFalse(Lrc.endsEarly("[00:01.00]a", 100));
        assertFalse(Lrc.endsEarly(AKANE_HALF, 0));
        // 歌詞の行が無い（♪ だけ）なら判定しない
        assertFalse(Lrc.endsEarly("[00:30.00]♪", 225));
    }

    @Test
    public void fewerSyncedLinesThanPlainLinesIsPartial() {
        assertTrue(Lrc.looksPartial(AKANE_HALF, plainLines(29), 0));
        // 時刻は最後まであっても、行が大きく足りない
        String sparse = "[00:10.00]a\n[01:30.00]b\n[03:00.00]c";
        assertTrue(Lrc.fewerLinesThanPlain(sparse, plainLines(10)));
        assertFalse(Lrc.fewerLinesThanPlain(sparse, plainLines(4)));
        assertFalse(Lrc.fewerLinesThanPlain(sparse, null));
        // 繰り返すサビ（1 行に時刻が 2 つ）は 2 行と数える
        assertFalse(Lrc.fewerLinesThanPlain("[00:10.00][01:10.00]a\n[00:20.00][01:20.00]b\n"
                + "[00:30.00][01:30.00]c\n[00:40.00][01:40.00]d\n[00:50.00]e", plainLines(9)));
    }

    // ---- lrclib の選び方 ----

    private static String entry(String synced, String plain, double dur) {
        return "{\"trackName\":\"茜\",\"artistName\":\"ヨルシカ\",\"duration\":" + dur
                + ",\"instrumental\":false,\"plainLyrics\":" + (plain == null ? "null" : "\"" + json(plain) + "\"")
                + ",\"syncedLyrics\":\"" + json(synced) + "\"}";
    }

    private static String json(String s) {
        return s.replace("\n", "\\n");
    }

    private static final String AKANE_FULL = AKANE_HALF + "[01:37.39] 微睡む朝日の向こう側の\n"
            + "[02:30.00] 茜よその声を聞かせて\n[03:22.39] からだを弛ませて\n";

    @Test
    public void completeEntryBeatsAPartialOneWithACloserLength() {
        String body = "[" + entry(AKANE_HALF, plainLines(29), 225.0) + ","
                + entry(AKANE_FULL, plainLines(12), 222.0) + "]";
        assertEquals(AKANE_FULL, LyricsApi.pickBest(body, "茜", "ヨルシカ", 225));
        assertFalse(LyricsApi.choose(body, "茜", "ヨルシカ", 225).partial);
    }

    @Test
    public void onlyPartialEntriesGiveTheOneThatGoesFurthest() {
        String shorter = "[00:15.63] a\n[00:40.00] b\n";
        String body = "[" + entry(shorter, null, 225.0) + "," + entry(AKANE_HALF, null, 225.0) + "]";
        LyricsApi.Choice c = LyricsApi.choose(body, "茜", "ヨルシカ", 225);
        assertEquals(AKANE_HALF, c.synced);
        assertTrue(c.partial);
    }

    @Test
    public void lengthFromTheEntryIsUsedWhenThePlayerGivesNone() {
        String body = "[" + entry(AKANE_HALF, null, 225.0) + "]";
        assertTrue(LyricsApi.choose(body, "茜", "ヨルシカ", 0).partial);
    }

    @Test
    public void noMatchingEntryGivesNothing() {
        assertNull(LyricsApi.choose("[]", "茜", "ヨルシカ", 225));
    }
}
