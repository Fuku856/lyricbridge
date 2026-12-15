package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/** タイミング補正：合計（全体 + プレイヤー + 曲）と、プレイヤーごとの補正の保存。 */
public class OffsetTotalTest {

    /** SharedPreferences の代わり。保存されたキーと値をそのまま見られる。 */
    private static final class MapStore implements Prefs.IntStore {
        final Map<String, Object> map = new HashMap<>();

        @Override
        public int getInt(String key, int def) {
            Object v = map.get(key);
            return v instanceof Integer ? (Integer) v : def;
        }

        @Override
        public void putInt(String key, int value) {
            map.put(key, value);
        }

        @Override
        public void remove(String key) {
            map.remove(key);
        }
    }

    private static final String PKG = "com.amazon.mp3";

    // ---- 合計 ----

    @Test
    public void totalAddsAllParts() {
        assertEquals(0, Prefs.totalOffsetMs(0, 0, 0));
        assertEquals(400, Prefs.totalOffsetMs(100, 500, -200));
        assertEquals(0, Prefs.totalOffsetMs(-300, 500, -200));
    }

    @Test
    public void offsetFromReadsTheRightKeys() {
        MapStore st = new MapStore();
        st.map.put("global_offset_ms", 100);
        st.map.put("player_off_" + PKG, 500);
        st.map.put("off_track1", -200);
        // 別のプレイヤー・別の曲の値は混ざらない
        st.map.put("player_off_com.other", 3000);
        st.map.put("off_track2", 7000);

        assertEquals(400, Prefs.offsetFrom(st, PKG, "track1"));
        assertEquals(100 + 3000 + 7000, Prefs.offsetFrom(st, "com.other", "track2"));
        assertEquals(100 - 200, Prefs.offsetFrom(st, "com.unknown", "track1"));
        assertEquals(0, Prefs.offsetFrom(new MapStore(), PKG, "track1"));
    }

    @Test
    public void emptyPackageHasNoPlayerOffset() {
        MapStore st = new MapStore();
        st.map.put("player_off_", 900); // もし残っていても読まない
        st.map.put("global_offset_ms", 100);
        assertNull(Prefs.playerOffsetKey(""));
        assertEquals(0, Prefs.readPlayerOffset(st, ""));
        assertEquals(100, Prefs.offsetFrom(st, "", "track1"));
    }

    // ---- 保存 ----

    @Test
    public void writeStoresUnderPackageKey() {
        MapStore st = new MapStore();
        Prefs.writePlayerOffset(st, PKG, 400);
        assertEquals(Collections.singletonMap("player_off_" + PKG, (Object) 400), st.map);
        assertEquals(400, Prefs.readPlayerOffset(st, PKG));
    }

    @Test
    public void writeClampsToTenSeconds() {
        MapStore st = new MapStore();
        Prefs.writePlayerOffset(st, PKG, 12_345);
        assertEquals(10_000, Prefs.readPlayerOffset(st, PKG));
        Prefs.writePlayerOffset(st, PKG, -99_999);
        assertEquals(-10_000, Prefs.readPlayerOffset(st, PKG));
        Prefs.writePlayerOffset(st, PKG, 10_000);
        assertEquals(10_000, Prefs.readPlayerOffset(st, PKG));
    }

    @Test
    public void writingZeroRemovesTheKey() {
        MapStore st = new MapStore();
        Prefs.writePlayerOffset(st, PKG, 500);
        Prefs.writePlayerOffset(st, PKG, 0);
        assertFalse(st.map.containsKey("player_off_" + PKG));
        assertTrue(st.map.isEmpty());
    }

    @Test
    public void writeWithEmptyPackageDoesNothing() {
        MapStore st = new MapStore();
        Prefs.writePlayerOffset(st, "", 500);
        assertTrue(st.map.isEmpty());
    }

    // ---- 一覧 ----

    @Test
    public void listHasOnlyPlayerOffsets() {
        Map<String, Object> all = new HashMap<>();
        all.put("player_off_" + PKG, 500);
        all.put("player_off_com.other", -300);
        all.put("player_off_com.zero", 0);
        all.put("player_off_", 700);
        all.put("player_off_com.bad", "x");
        all.put("global_offset_ms", 100);
        all.put("off_track1", -200);
        all.put("off_player_off_x", 50); // 曲のキーは曲 ID がどうであれ対象外
        all.put("proxy", true);
        all.put("seen_pkgs", Collections.singleton(PKG));

        Map<String, Integer> expected = new HashMap<>();
        expected.put(PKG, 500);
        expected.put("com.other", -300);
        assertEquals(expected, Prefs.playerOffsetsIn(all));
    }

    @Test
    public void listIsEmptyWithoutPlayerOffsets() {
        assertTrue(Prefs.playerOffsetsIn(Collections.singletonMap("global_offset_ms", 500)).isEmpty());
    }
}
