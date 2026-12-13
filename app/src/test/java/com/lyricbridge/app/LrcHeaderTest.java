package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import java.util.List;

import org.junit.Test;

/** Lrc.withTitleHeader: 0 秒に曲名、0.5 秒に最初の歌詞行。 */
public class LrcHeaderTest {

    @Test
    public void movesFirstLineToHalfSecondAndDropsTheOriginal() {
        String out = Lrc.withTitleHeader("[ar:A]\n[00:20.00]one\n[00:25.00]two", "Song");
        assertEquals("[00:00.00]Song\n[00:00.50]one\n[ar:A]\n[00:25.00]two", out);
        List<Lrc.Line> lines = Lrc.parse(out);
        assertEquals(3, lines.size());
        assertEquals(0, lines.get(0).timeMs);
        assertEquals("Song", lines.get(0).text);
        assertEquals(500, lines.get(1).timeMs);
        assertEquals("one", lines.get(1).text);
        assertEquals(25_000, lines.get(2).timeMs);
    }

    @Test
    public void keepsOtherTimesOfARepeatedFirstLine() {
        String out = Lrc.withTitleHeader("[00:10.00][01:10.00]chorus\n[00:15.00]verse", "Song");
        List<Lrc.Line> lines = Lrc.parse(out);
        assertEquals(4, lines.size());
        assertEquals(500, lines.get(1).timeMs);
        assertEquals("chorus", lines.get(1).text);
        assertEquals(15_000, lines.get(2).timeMs);
        assertEquals(70_000, lines.get(3).timeMs);
        assertEquals("chorus", lines.get(3).text);
    }

    @Test
    public void dropsEmptyMarkersBeforeTheFirstLineOnly() {
        String out = Lrc.withTitleHeader("[00:00.00]\n[00:03.00]\n[00:20.00]one\n[00:30.00]\n[00:40.00]two", "Song");
        assertEquals("[00:00.00]Song\n[00:00.50]one\n[00:30.00]\n[00:40.00]two", out);
    }

    @Test
    public void leavesAnEarlyFirstLineWhereItIs() {
        String out = Lrc.withTitleHeader("[00:00.30]one\n[00:05.00]two", "Song");
        assertEquals("[00:00.00]Song\n[00:00.30]one\n[00:05.00]two", out);
    }

    @Test
    public void unchangedWhenALineStartsAtZero() {
        String raw = "[00:00.00]one\n[00:05.00]two";
        assertSame(raw, Lrc.withTitleHeader(raw, "Song"));
    }

    @Test
    public void unchangedWithoutTitleOrLines() {
        String raw = "[00:05.00]one";
        assertSame(raw, Lrc.withTitleHeader(raw, ""));
        assertSame(raw, Lrc.withTitleHeader(raw, null));
        String noLines = "[ar:A]\nplain text";
        assertSame(noLines, Lrc.withTitleHeader(noLines, "Song"));
    }

    @Test
    public void worksAfterATimingShift() {
        String shifted = Lrc.shift("[00:20.00]one\n[00:25.00]two", -1000);
        String out = Lrc.withTitleHeader(shifted, "Song");
        assertEquals("[00:00.00]Song\n[00:00.50]one\n[00:24.00]two", out);
    }

    @Test
    public void titleWithATimeLikeTagStaysALine() {
        String out = Lrc.withTitleHeader("[00:20.00]one", "Intro [0:45]");
        List<Lrc.Line> lines = Lrc.parse(out);
        assertEquals(2, lines.size());
        assertEquals("Intro (0:45)", lines.get(0).text);
        assertEquals(0, lines.get(0).timeMs);
        assertEquals("one", lines.get(1).text);
    }

    // ---- Lrc.titleLine: 歌詞を出さないときの 1 行 ----

    @Test
    public void titleLineUsesTitleThenArtistThenANote() {
        assertEquals("[00:00.00]Song", Lrc.titleLine("Song", "Artist"));
        assertEquals("[00:00.00]Artist", Lrc.titleLine("", "Artist"));
        assertEquals("[00:00.00]Artist", Lrc.titleLine(null, " Artist "));
        assertEquals("[00:00.00]" + Lrc.NO_NAME_LINE, Lrc.titleLine("", ""));
        assertEquals("[00:00.00]" + Lrc.NO_NAME_LINE, Lrc.titleLine(null, null));
    }

    @Test
    public void titleLineAlwaysParsesToOneLine() {
        for (String t : new String[]{"Song [2:30]", "[01:02.03]", "a\nb", "  ", "Song"}) {
            List<Lrc.Line> lines = Lrc.parse(Lrc.titleLine(t, ""));
            assertEquals(t, 1, lines.size());
            assertEquals(0, lines.get(0).timeMs);
        }
        assertEquals("(01:02.03)", Lrc.parse(Lrc.titleLine("[01:02.03]", "")).get(0).text);
        assertEquals("a b", Lrc.parse(Lrc.titleLine("a\nb", "")).get(0).text);
    }
}
