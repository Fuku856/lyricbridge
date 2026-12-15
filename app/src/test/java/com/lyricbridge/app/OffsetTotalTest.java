package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 歌詞に掛けるタイミング補正の合計（全体 + プレイヤー + 曲）。 */
public class OffsetTotalTest {

    @Test
    public void allZeroByDefault() {
        assertEquals(0, Prefs.totalOffsetMs(0, 0, 0));
    }

    @Test
    public void eachPartCounts() {
        assertEquals(500, Prefs.totalOffsetMs(500, 0, 0));
        assertEquals(300, Prefs.totalOffsetMs(0, 300, 0));
        assertEquals(-200, Prefs.totalOffsetMs(0, 0, -200));
    }

    @Test
    public void partsAddUp() {
        // 全体 +0.1、プレイヤー（Bluetooth で遅れるプレイヤー）+0.5、曲 −0.2
        assertEquals(400, Prefs.totalOffsetMs(100, 500, -200));
    }

    @Test
    public void partsCanCancelOut() {
        assertEquals(0, Prefs.totalOffsetMs(500, -500, 0));
        assertEquals(0, Prefs.totalOffsetMs(-300, 500, -200));
    }

    @Test
    public void eachPartCanUseTheFullRange() {
        int max = Prefs.MAX_OFFSET_MS;
        assertEquals(3 * max, Prefs.totalOffsetMs(max, max, max));
        assertEquals(-3 * max, Prefs.totalOffsetMs(-max, -max, -max));
    }
}
