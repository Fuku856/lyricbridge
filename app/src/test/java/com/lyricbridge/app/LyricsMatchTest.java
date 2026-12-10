package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** lrclib の応答から「同じ曲」だけを選ぶロジックのテスト（ネットワークなし）。 */
public class LyricsMatchTest {

    private static String item(String track, String artist, double dur, String synced) {
        return "{\"trackName\":\"" + track + "\",\"artistName\":\"" + artist + "\","
                + "\"duration\":" + dur + ",\"syncedLyrics\":"
                + (synced == null ? "null" : "\"" + synced + "\"") + "}";
    }

    @Test
    public void titleMatchesIgnoresPunctuationAndCase() {
        assertTrue(TrackNames.titleMatches("Don't Stop Me Now", "dont stop me now"));
        assertTrue(TrackNames.titleMatches("Ustala (Remastered)", "Ustala"));
        assertFalse(TrackNames.titleMatches("", "Ustala"));
        assertFalse(TrackNames.titleMatches("Cherta", "Ustala"));
    }

    @Test
    public void pickBestPrefersClosestDuration() {
        String body = "[" + item("Ustala", "Tracktor Bowling", 290, "[00:01.00]far")
                + "," + item("Ustala", "Tracktor Bowling", 283, "[00:01.00]close") + "]";
        assertEquals("[00:01.00]close", LyricsApi.pickBest(body, "Ustala", "Tracktor Bowling", 282));
    }

    @Test
    public void pickBestRejectsOtherArtistOrLength() {
        String body = "[" + item("Ustala", "Someone Else", 282, "[00:01.00]x")
                + "," + item("Ustala", "Tracktor Bowling", 200, "[00:01.00]y") + "]";
        assertNull(LyricsApi.pickBest(body, "Ustala", "Tracktor Bowling", 282));
    }

    @Test
    public void pickBestSkipsUnsynced() {
        String body = "[" + item("Ustala", "Tracktor Bowling", 282, null) + "]";
        assertNull(LyricsApi.pickBest(body, "Ustala", "Tracktor Bowling", 282));
    }

    @Test
    public void pickBestWithoutDurationChecksTitleAndArtist() {
        String body = "[" + item("Ustala", "Tracktor Bowling", 282, "[00:01.00]ok") + "]";
        assertEquals("[00:01.00]ok", LyricsApi.pickBest(body, "Ustala", "Tracktor Bowling", 0));
    }

    @Test
    public void lrcParseHandlesMultipleTagsAndFractions() {
        List<Lrc.Line> lines = Lrc.parse("[ar:x]\n[00:02.5]b\n[00:01.00][00:03.123]a\n[00:04.00]\n");
        assertEquals(3, lines.size());
        assertEquals(1000, lines.get(0).timeMs);
        assertEquals("a", lines.get(0).text);
        assertEquals(2500, lines.get(1).timeMs);
        assertEquals(3123, lines.get(2).timeMs);
        assertEquals(1, Lrc.indexAt(lines, 2600));
        assertEquals(-1, Lrc.indexAt(lines, 500));
    }
}
