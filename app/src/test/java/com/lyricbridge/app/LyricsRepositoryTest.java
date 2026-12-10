package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 歌詞を探す順番とキャッシュの扱い。 */
public class LyricsRepositoryTest {

    private static final String ID = LyricsStore.trackId("a", "t", 100);

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private LyricsStore store;
    private final Fake local = new Fake(LyricsSource.LOCAL);
    private final Fake lrclib = new Fake(LyricsSource.LRCLIB);

    @Before
    public void setUp() {
        store = new LyricsStore(tmp.getRoot());
    }

    private static final class Fake implements LyricsProvider {
        final String id;
        String raw;
        int calls;

        Fake(String id) {
            this.id = id;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String fetch(String artist, String title, long durationSec) {
            calls++;
            return raw;
        }

        @Override
        public List<Candidate> search(String query) {
            return Collections.emptyList();
        }
    }

    private LyricsRepository.Result resolve(LyricsProvider... order) {
        return LyricsRepository.resolve(store, Arrays.asList(order), "a", "t", 100);
    }

    @Test
    public void localFileAddedLaterBeatsCache() {
        store.writeCache(ID, "[00:01.00]net", LyricsSource.LRCLIB);
        assertEquals(LyricsSource.LRCLIB, resolve(local, lrclib).source);
        local.raw = "[00:01.00]file";
        assertEquals("[00:01.00]file", resolve(local, lrclib).raw);
        // 順番を変えればキャッシュが先
        assertEquals("[00:01.00]net", resolve(lrclib, local).raw);
        assertEquals(0, lrclib.calls);
    }

    @Test
    public void localFileIsReadEveryTime() {
        local.raw = "[00:01.00]old";
        resolve(local, lrclib);
        local.raw = "[00:01.00]edited";
        assertEquals("[00:01.00]edited", resolve(local, lrclib).raw);
        assertNull(store.readCache(ID));
    }

    @Test
    public void staleLocalCacheIsNotServedAsNetworkResult() {
        // v0.6.0 は端末内の歌詞もキャッシュしていた
        store.writeCache(ID, "[00:01.00]deleted file", LyricsSource.LOCAL);
        lrclib.raw = "[00:01.00]net";
        assertEquals("[00:01.00]net", resolve(local, lrclib).raw);
        assertEquals(LyricsSource.LRCLIB, store.readCache(ID).source);
    }

    @Test
    public void networkResultIsCached() {
        lrclib.raw = "[00:01.00]net";
        resolve(local, lrclib);
        resolve(local, lrclib);
        assertEquals(1, lrclib.calls);
    }

    @Test
    public void legacyCacheWithoutSourceIsStillUsed() {
        store.writeCache(ID, "[00:01.00]v05", LyricsSource.CACHE);
        assertEquals("[00:01.00]v05", resolve(local, lrclib).raw);
        assertEquals(0, lrclib.calls);
    }

    @Test
    public void manualChoiceComesFirst() {
        local.raw = "[00:01.00]file";
        store.writeManual(ID, "[00:01.00]mine");
        assertEquals("[00:01.00]mine", resolve(local, lrclib).raw);
        store.markNoLyrics(ID);
        assertTrue(resolve(local, lrclib).disabled);
    }
}
