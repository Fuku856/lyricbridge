package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TileLookTest {

    @Test
    public void withoutAccessAsksForSetup() {
        assertEquals(TileLook.SETUP, TileLook.of(true, false, false));
        assertEquals(TileLook.SETUP, TileLook.of(false, false, false));
        assertFalse(TileLook.SETUP.getActive());
    }

    @Test
    public void offWinsOverConnection() {
        // Android 13 以下はオフでもつながったままなので、接続よりオフを先に見る
        assertEquals(TileLook.OFF, TileLook.of(false, true, true));
        assertEquals(TileLook.OFF, TileLook.of(false, true, false));
        assertFalse(TileLook.OFF.getActive());
    }

    @Test
    public void onShowsWhetherConnected() {
        assertEquals(TileLook.ON, TileLook.of(true, true, true));
        assertEquals(TileLook.CONNECTING, TileLook.of(true, true, false));
        assertTrue(TileLook.ON.getActive());
        assertTrue(TileLook.CONNECTING.getActive());
    }
}
