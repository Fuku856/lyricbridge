package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 曲名とアーティスト名の表記ゆれ。 */
public class TrackNamesTest {

    @Test
    public void normUnifiesWidthAndCase() {
        assertEquals(TrackNames.norm("ABC 123"), TrackNames.norm("ＡＢＣ　１２３"));
        assertEquals(TrackNames.norm("ガンダム"), TrackNames.norm("ｶﾞﾝﾀﾞﾑ"));
        assertEquals("dontstop", TrackNames.norm("Don't Stop!"));
    }

    @Test
    public void cleanTitleDropsNotes() {
        assertEquals("Song", TrackNames.cleanTitle("Song (feat. Someone)"));
        assertEquals("Song", TrackNames.cleanTitle("Song [with Someone]"));
        assertEquals("Song", TrackNames.cleanTitle("Song ft. Someone"));
        assertEquals("Song", TrackNames.cleanTitle("Song - Remastered 2011"));
        assertEquals("Song", TrackNames.cleanTitle("Song - 2011 Remaster"));
        assertEquals("Song", TrackNames.cleanTitle("Song (Official Music Video)"));
        assertEquals("千本桜", TrackNames.cleanTitle("千本桜（feat.初音ミク）"));
    }

    @Test
    public void cleanTitleKeepsRealTitles() {
        for (String t : new String[]{"Dancing (With Myself)", "Song - Live", "Song (Acoustic)",
                "Left Right", "Without You", "(I Can't Get No) Satisfaction", "Lift Me Up", "(feat. X)",
                "Stereo Hearts", "Artist - Song"}) {
            assertEquals(t.startsWith("Dancing") ? "Dancing" : t, TrackNames.cleanTitle(t));
        }
    }

    @Test
    public void titlesMatchWithoutNotes() {
        assertTrue(TrackNames.titleMatches("猫 (feat. X)", "猫"));
        assertTrue(TrackNames.titleMatches("Song - Remastered 2011", "Song (Remaster)"));
        assertFalse(TrackNames.titleMatches("猫", "猫とアレルギー"));
        assertFalse(TrackNames.titleMatches("", ""));
    }

    @Test
    public void anySharedArtistIsEnough() {
        assertTrue(TrackNames.artistMatches("Ado, 初音ミク", "Ado"));
        assertTrue(TrackNames.artistMatches("嵐", "嵐 feat. X"));
        assertTrue(TrackNames.artistMatches("AC/DC", "AC/DC"));
        assertTrue(TrackNames.artistMatches("A & B", "B × C"));
        assertFalse(TrackNames.artistMatches("Ado", "Adolf"));
        assertFalse(TrackNames.artistMatches("", "Ado"));
    }

    @Test
    public void primaryArtistKeepsBandNames() {
        assertEquals("Ado", TrackNames.primaryArtist("Ado, 初音ミク"));
        assertEquals("AC/DC", TrackNames.primaryArtist("AC/DC"));
        assertEquals("Simon & Garfunkel", TrackNames.primaryArtist("Simon & Garfunkel"));
        assertEquals("TOMORROW X TOGETHER", TrackNames.primaryArtist("TOMORROW X TOGETHER"));
    }
}
