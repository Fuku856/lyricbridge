package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 保存した歌詞の一覧（曲名の保存と読み出し、1 曲ずつの削除）。 */
public class LyricsLibraryTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private LyricsStore store;

    @Before
    public void setUp() {
        store = new LyricsStore(tmp.getRoot());
    }

    private static LyricsStore.Track track(String artist, String title, long sec) {
        return new LyricsStore.Track(artist, title, sec);
    }

    @Test
    public void cachedLyricsKeepTheSongName() {
        String id = LyricsStore.trackId("YOASOBI", "夜に駆ける", 261);
        store.writeCache(id, "[00:01.00]a", LyricsSource.LRCLIB, track("YOASOBI", "夜に駆ける", 261));

        List<LyricsStore.Item> items = store.listCache();
        assertEquals(1, items.size());
        LyricsStore.Item it = items.get(0);
        assertEquals(id, it.id);
        assertEquals("YOASOBI", it.artist);
        assertEquals("夜に駆ける", it.title);
        assertEquals(261, it.durSec);
        assertEquals(LyricsSource.LRCLIB, it.source);
        assertFalse(it.partial);
        assertTrue(it.bytes > 0);
    }

    @Test
    public void oldLyricsWithoutANameFallBackToTheLrcTags() {
        store.writeCache("old", "[ti:Song]\n[ar:Singer]\n[00:01.00]a", LyricsSource.LRCLIB);
        store.writeCache("bare", "[00:01.00]a", LyricsSource.LRCLIB);

        LyricsStore.Item tagged = find(store.listCache(), "old");
        assertEquals("Song", tagged.title);
        assertEquals("Singer", tagged.artist);
        assertEquals(0, tagged.durSec);
        LyricsStore.Item bare = find(store.listCache(), "bare");
        assertEquals("", bare.title);
        assertEquals("", bare.artist);
    }

    @Test
    public void replayingAnOldSongFillsInItsName() {
        store.writeCache("old", "[00:01.00]a", LyricsSource.LRCLIB);
        store.backfillTrack("old", track("A", "T", 100));
        assertEquals("T", find(store.listCache(), "old").title);

        // 既にある曲名は書き換えない
        store.backfillTrack("old", track("B", "U", 50));
        assertEquals("T", find(store.listCache(), "old").title);
    }

    @Test
    public void backfillDoesNotCreateEntries() {
        store.backfillTrack("none", track("A", "T", 100));
        assertTrue(store.listCache().isEmpty());
        assertTrue(store.listManual().isEmpty());
        assertFalse(new File(tmp.getRoot(), "lyrics/none.meta").exists());
    }

    @Test
    public void partialLyricsAreMarked() {
        store.writePartialCache("p", "[00:01.00]a", LyricsSource.KUGOU, "lrclib", track("A", "T", 200));
        assertTrue(find(store.listCache(), "p").partial);
    }

    @Test
    public void manualListHasChosenLyricsAndTurnedOffSongs() {
        store.writeManual("m1", "[00:01.00]a", track("A", "Chosen", 100));
        store.markNoLyrics("m2", track("B", "Off", 120));

        List<LyricsStore.Item> items = store.listManual();
        assertEquals(2, items.size());
        LyricsStore.Item chosen = find(items, "m1");
        assertEquals("Chosen", chosen.title);
        assertFalse(chosen.disabled);
        LyricsStore.Item off = find(items, "m2");
        assertEquals("Off", off.title);
        assertTrue(off.disabled);
        assertEquals(0, off.bytes);
    }

    @Test
    public void namesStayOnOneLine() {
        store.writeCache("n", "[00:01.00]a", LyricsSource.LRCLIB, track("A\nB", "T\r\nU", 10));
        LyricsStore.Item it = find(store.listCache(), "n");
        assertEquals("A B", it.artist);
        assertEquals("T  U", it.title);
        assertEquals(10, it.durSec);
    }

    @Test
    public void deletingOneSongRemovesItsName() {
        store.writeCache("a", "[00:01.00]a", LyricsSource.LRCLIB, track("A", "T", 10));
        store.writeCache("b", "[00:01.00]b", LyricsSource.LRCLIB, track("B", "U", 10));
        store.clearCache("a");
        List<LyricsStore.Item> items = store.listCache();
        assertEquals(1, items.size());
        assertEquals("b", items.get(0).id);
        assertFalse(new File(tmp.getRoot(), "lyrics/a.meta").exists());

        store.writeManual("m", "[00:01.00]a", track("A", "T", 10));
        store.clearManual("m");
        assertTrue(store.listManual().isEmpty());
        assertFalse(new File(tmp.getRoot(), "lyrics_manual/m.meta").exists());
    }

    @Test
    public void newestFirst() {
        store.writeCache("old", "[00:01.00]a", LyricsSource.LRCLIB, track("A", "Old", 10));
        store.writeCache("new", "[00:01.00]a", LyricsSource.LRCLIB, track("A", "New", 10));
        assertTrue(new File(tmp.getRoot(), "lyrics/old.lrc").setLastModified(System.currentTimeMillis() - 60_000));
        assertEquals("new", store.listCache().get(0).id);
    }

    @Test
    public void namesDoNotCountAsSongs() {
        store.writeCache("a", "[00:01.00]a", LyricsSource.LRCLIB, track("A", "T", 10));
        assertEquals(1, store.cacheStats().count);
        store.writeManual("m", "[00:01.00]a", track("A", "T", 10));
        assertEquals(1, store.manualStats().count);
    }

    @Test
    public void lookupStoresTheSongName() {
        String id = LyricsStore.trackId("a", "t", 100);
        LyricsRepository.resolve(store, java.util.Collections.singletonList(new FixedProvider()), "a", "t", 100,
                new FetchToken());
        LyricsStore.Item it = find(store.listCache(), id);
        assertEquals("a", it.artist);
        assertEquals("t", it.title);
        assertEquals(100, it.durSec);
    }

    private static LyricsStore.Item find(List<LyricsStore.Item> items, String id) {
        for (LyricsStore.Item it : items) {
            if (it.id.equals(id)) {
                return it;
            }
        }
        throw new AssertionError("no item " + id);
    }

    /** 曲の終わりまで歌詞がある lrclib。 */
    private static final class FixedProvider implements LyricsProvider {
        @Override
        public String id() {
            return LyricsSource.LRCLIB;
        }

        @Override
        public Lookup fetch(String artist, String title, long durSec, FetchToken token) {
            return Lookup.of("[00:01.00]a\n[01:30.00]b");
        }

        @Override
        public List<Candidate> search(String query) {
            return java.util.Collections.emptyList();
        }
    }
}
