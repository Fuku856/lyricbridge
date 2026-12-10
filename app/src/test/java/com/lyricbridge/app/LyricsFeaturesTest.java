package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.Test;

/** タイミング補正・手動検索・端末内 LRC のテスト。 */
public class LyricsFeaturesTest {

    // ---- Lrc.shift ----

    @Test
    public void shiftMovesEveryTimestampAndKeepsTags() {
        String raw = "[ar:Artist]\n[00:01.00]a\n[00:02.50][01:00.00]b";
        String out = Lrc.shift(raw, 500);
        assertEquals("[ar:Artist]\n[00:01.50]a\n[00:03.00][01:00.50]b", out);
    }

    @Test
    public void shiftClampsNegativeToZero() {
        List<Lrc.Line> lines = Lrc.parse(Lrc.shift("[00:00.30]a\n[00:02.00]b", -1000));
        assertEquals(0, lines.get(0).timeMs);
        assertEquals(1000, lines.get(1).timeMs);
    }

    @Test
    public void shiftZeroReturnsSameString() {
        String raw = "[00:01.234]a";
        assertEquals(raw, Lrc.shift(raw, 0));
    }

    @Test
    public void shiftRoundTripsLongTimes() {
        List<Lrc.Line> lines = Lrc.parse(Lrc.shift("[12:34.56]x", 100));
        assertEquals(12 * 60000 + 34 * 1000 + 660, lines.get(0).timeMs);
    }

    @Test
    public void plainStripsTimestamps() {
        assertEquals("a\nb", Lrc.plain("[ti:t]\n[00:01.00]a\n[00:02.00]b\n"));
    }

    @Test
    public void normalizeAppliesOffsetTagOnce() {
        // 正の offset は歌詞を早める
        String out = Lrc.normalize("[ti:x]\n[offset:+500]\n[00:02.00]a");
        assertEquals(1500, Lrc.parse(out).get(0).timeMs);
        assertFalse(out.contains("offset"));
        assertEquals(out, Lrc.normalize(out));
        assertEquals(2300, Lrc.parse(Lrc.normalize("[offset: -300]\n[00:02.00]a")).get(0).timeMs);
    }

    @Test
    public void normalizeDropsWordTimes() {
        assertEquals("[00:01.00]Hello world",
                Lrc.normalize("[00:01.00]<00:01.00>Hello <00:01.50>world"));
        assertEquals("[00:01.00]I <3 you", Lrc.normalize("[00:01.00]I <3 you"));
    }

    // ---- lrclib の候補 ----

    @Test
    public void parseCandidatesReadsFields() {
        String body = "[{\"id\":1,\"trackName\":\"夜に駆ける\",\"artistName\":\"YOASOBI\",\"albumName\":\"THE BOOK\","
                + "\"duration\":261.0,\"plainLyrics\":\"a\",\"syncedLyrics\":\"[00:01.00]a\"},"
                + "{\"id\":2,\"trackName\":\"x\",\"artistName\":\"y\",\"albumName\":null,"
                + "\"duration\":100,\"plainLyrics\":\"b\",\"syncedLyrics\":null}]";
        List<Candidate> c = LyricsApi.parseCandidates(body);
        assertEquals(2, c.size());
        assertEquals("夜に駆ける", c.get(0).trackName);
        assertEquals(261, c.get(0).durationSec);
        assertTrue(c.get(0).isSynced());
        assertFalse(c.get(1).isSynced());
        assertEquals("", c.get(1).albumName);
        assertEquals("b", c.get(1).plainLyrics);
    }

    // ---- 端末内 LRC ----

    @Test
    public void fileNameWithArtist() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "YOASOBI - 夜に駆ける.lrc");
        assertEquals("YOASOBI", e.artist);
        assertEquals("夜に駆ける", e.title);
    }

    @Test
    public void fileNameWithoutArtist() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "Lemon.LRC");
        assertEquals("", e.artist);
        assertEquals("Lemon", e.title);
    }

    @Test
    public void tagsOverrideFileName() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "track01.lrc");
        LocalLrcProvider.applyTags(e, "[ti:Lemon]\n[ar:米津玄師]\n[length: 04:15]\n[00:01.00]x");
        assertEquals("Lemon", e.title);
        assertEquals("米津玄師", e.artist);
        assertEquals(255, e.lengthSec);
    }

    @Test
    public void matchesRequiresTitleAndKnownArtistAndLength() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "米津玄師 - Lemon.lrc");
        e.lengthSec = 255;
        assertTrue(LocalLrcProvider.matches(e, "米津玄師", "Lemon", 256));
        assertTrue(LocalLrcProvider.matches(e, "", "Lemon", 0));
        assertFalse(LocalLrcProvider.matches(e, "Other", "Lemon", 256));
        assertFalse(LocalLrcProvider.matches(e, "米津玄師", "Lemon", 300));
        assertFalse(LocalLrcProvider.matches(e, "米津玄師", "Flamingo", 255));
    }

    @Test
    public void shortCjkTitleMatchesExactly() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "あいみょん - 愛を伝えたいだとか.lrc");
        assertTrue(LocalLrcProvider.matches(e, "あいみょん", "愛を伝えたいだとか", 0));
        LocalLrcProvider.Entry s = LocalLrcProvider.fromFileName("u", "猫.lrc");
        assertTrue(LocalLrcProvider.matches(s, "DISH//", "猫", 0));
    }

    @Test
    public void partialTitleNeedsArtistOrLength() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "Love.lrc");
        assertFalse(LocalLrcProvider.matches(e, "Taylor Swift", "Love Story", 235));
        assertTrue(LocalLrcProvider.matches(e, "Taylor Swift", "Love (Remastered)", 235));
        e.lengthSec = 235;
        assertTrue(LocalLrcProvider.matches(e, "Taylor Swift", "Love Story", 235));
    }

    @Test
    public void queryMatchesAllWords() {
        LocalLrcProvider.Entry e = LocalLrcProvider.fromFileName("u", "YOASOBI - 夜に駆ける.lrc");
        assertTrue(LocalLrcProvider.matchesQuery(e, "yoasobi 夜に"));
        assertFalse(LocalLrcProvider.matchesQuery(e, "yoasobi アイドル"));
        assertFalse(LocalLrcProvider.matchesQuery(e, "  "));
    }

    @Test
    public void decodeReadsUtf8AndShiftJis() {
        String text = "[ti:夜に駆ける]";
        assertEquals(text, LocalLrcProvider.decode(text.getBytes(StandardCharsets.UTF_8), false));
        assertEquals(text, LocalLrcProvider.decode(text.getBytes(Charset.forName("windows-31j")), false));
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a'};
        assertEquals("a", LocalLrcProvider.decode(bom, false));
    }

    @Test
    public void decodeTruncatedUtf8IsNotTakenForShiftJis() {
        byte[] full = "[ti:夜]".getBytes(StandardCharsets.UTF_8);
        // "夜" (3 バイト) の途中で切る
        byte[] cut = java.util.Arrays.copyOf(full, 5);
        assertEquals("[ti:", LocalLrcProvider.decode(cut, true));
    }

    @Test
    public void trackIdMatchesV05CacheName() {
        String key = "v5|a|t|10";
        assertEquals(Integer.toHexString(key.hashCode()), LyricsStore.trackId("a", "t", 10));
    }
}
