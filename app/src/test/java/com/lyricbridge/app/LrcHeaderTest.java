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
}
