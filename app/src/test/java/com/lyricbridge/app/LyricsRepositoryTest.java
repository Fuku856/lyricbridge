package com.lyricbridge.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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

    @org.junit.After
    public void tearDown() {
        LyricsRepository.partialWaitMs = PARTIAL_WAIT_MS;
    }

    private static final long PARTIAL_WAIT_MS = LyricsRepository.partialWaitMs;

    private static final class Fake implements LyricsProvider {
        final String id;
        String raw;
        /** 途中までしかない歌詞として返す */
        boolean partial;
        /** 途中までの歌詞を返し、探しきれなかったと伝える */
        boolean incomplete;
        boolean offline;
        long delayMs;
        /** 指定すると、ほかのソースと同時に走っていなければ ERROR を返す */
        java.util.concurrent.CountDownLatch meet;
        volatile int calls;

        Fake(String id) {
            this.id = id;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public Lookup fetch(String artist, String title, long durationSec, FetchToken token) {
            calls++;
            if (meet != null) {
                meet.countDown();
                try {
                    if (!meet.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                        return Lookup.ERROR;
                    }
                } catch (InterruptedException e) {
                    return Lookup.ERROR;
                }
            }
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    return Lookup.ERROR;
                }
            }
            return offline ? Lookup.ERROR : Lookup.of(raw, partial || incomplete, incomplete);
        }

        @Override
        public List<Candidate> search(String query) {
            return Collections.emptyList();
        }
    }

    private LyricsRepository.Result resolve(LyricsProvider... order) {
        return LyricsRepository.resolve(store, Arrays.asList(order), "a", "t", 100, new FetchToken());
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

    @Test
    public void missIsRememberedUntilCleared() {
        assertNull(resolve(local, lrclib).raw);
        assertNull(resolve(local, lrclib).raw);
        assertEquals(1, lrclib.calls);
        local.raw = "[00:01.00]file"; // 端末内は毎回見る
        assertEquals("[00:01.00]file", resolve(local, lrclib).raw);
        local.raw = null;
        store.clearCache(ID);
        resolve(local, lrclib);
        assertEquals(2, lrclib.calls);
    }

    @Test
    public void laterSourceIsAskedWhenEarlierHasNothing() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        lrclib.raw = "[00:01.00]net";
        assertEquals(LyricsSource.LRCLIB, resolve(local, kugou, lrclib).source);
        assertEquals(1, kugou.calls);
        assertFalse(store.hasMiss(ID));
    }

    @Test
    public void missIsRememberedOnlyWhenEverySourceAnswered() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        lrclib.offline = true;
        assertTrue(resolve(kugou, lrclib).failed);
        assertFalse(store.hasMiss(ID));
        lrclib.offline = false;
        assertNull(resolve(kugou, lrclib).raw);
        assertTrue(store.hasMiss(ID));
        resolve(kugou, lrclib);
        assertEquals(2, kugou.calls);
        assertEquals(2, lrclib.calls);
    }

    @Test
    public void oldMissExpires() {
        store.markMiss(ID);
        assertTrue(store.hasMiss(ID));
        java.io.File f = new java.io.File(tmp.getRoot(), "lyrics/" + ID + ".miss");
        assertTrue(f.setLastModified(System.currentTimeMillis() - LyricsStore.MISS_TTL_MS - 1000));
        assertFalse(store.hasMiss(ID));
    }

    @Test
    public void networkErrorIsNotRemembered() {
        lrclib.offline = true;
        assertTrue(resolve(local, lrclib).failed);
        assertFalse(store.hasMiss(ID));
        lrclib.offline = false;
        lrclib.raw = "[00:01.00]net";
        assertEquals("[00:01.00]net", resolve(local, lrclib).raw);
    }

    @Test
    public void localFileIsFoundEvenWhenOffline() {
        lrclib.offline = true;
        local.raw = "[00:01.00]file";
        assertEquals("[00:01.00]file", resolve(lrclib, local).raw);
    }

    @Test
    public void skippedTrackAndLongVideoAreNotLookedUp() {
        FetchToken token = new FetchToken();
        token.cancel();
        LyricsRepository.resolve(store, Arrays.<LyricsProvider>asList(lrclib), "a", "t", 100, token);
        LyricsRepository.resolve(store, Arrays.<LyricsProvider>asList(lrclib), "a", "t",
                LyricsRepository.MAX_TRACK_SEC + 1, new FetchToken());
        assertEquals(0, lrclib.calls);
    }

    @Test
    public void rewritingLeavesNoTemporaryFiles() {
        store.writeCache(ID, "[00:01.00]one", LyricsSource.LRCLIB);
        store.writeCache(ID, "[00:01.00]two", LyricsSource.LRCLIB);
        assertEquals("[00:01.00]two", store.readCache(ID).raw);
        assertEquals(2, new java.io.File(tmp.getRoot(), "lyrics").list().length);
    }

    @Test
    public void missIsCheckedAgainWhenSourcesChange() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        assertNull(resolve(local, lrclib).raw);
        assertNull(resolve(local, lrclib).raw);
        assertEquals(1, lrclib.calls);
        // 新しいソースを有効にしたら、記録が残っていても探し直す
        kugou.raw = "[00:01.00]kugou";
        assertEquals("[00:01.00]kugou", resolve(local, kugou, lrclib).raw);
        assertEquals(1, kugou.calls);
    }

    @Test
    public void missKeyIgnoresOrderAndLocalFiles() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        assertEquals(LyricsRepository.missKey(Arrays.<LyricsProvider>asList(local, kugou, lrclib)),
                LyricsRepository.missKey(Arrays.<LyricsProvider>asList(lrclib, kugou)));
    }

    @Test
    public void cacheFromDisabledSourceIsNotUsed() {
        store.writeCache(ID, "[00:01.00]kugou", LyricsSource.KUGOU);
        lrclib.raw = "[00:01.00]net";
        // KuGou を無効にした（一覧に無い）ので、保存済みの KuGou の歌詞は使わず探し直す
        assertEquals("[00:01.00]net", resolve(local, lrclib).raw);
        assertEquals(LyricsSource.LRCLIB, store.readCache(ID).source);
    }

    @Test
    public void higherSourceWinsEvenWhenSlower() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        kugou.raw = "[00:01.00]kugou";
        kugou.delayMs = 300;
        lrclib.raw = "[00:01.00]net";
        assertEquals(LyricsSource.KUGOU, resolve(local, kugou, lrclib).source);
    }

    @Test
    public void networkSourcesAreAskedAtTheSameTime() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        // 2 つが同時に走っていないと、先に呼ばれた方は相手を待ちきれずに ERROR を返す
        java.util.concurrent.CountDownLatch meet = new java.util.concurrent.CountDownLatch(2);
        kugou.meet = meet;
        lrclib.meet = meet;
        LyricsRepository.Result r = resolve(local, kugou, lrclib);
        assertNull(r.raw);
        assertFalse(r.failed);
        assertEquals(1, kugou.calls);
        assertEquals(1, lrclib.calls);
        assertTrue(store.hasMiss(ID));
    }

    // ---- 途中までしかない歌詞 ----

    /** 途中までの判定を使う長さの曲（3 分 45 秒） */
    private static final long SONG_SEC = 225;
    private static final String SONG_ID = LyricsStore.trackId("a", "t", SONG_SEC);
    /** 1:10 で終わる歌詞（前半だけ同期した投稿） */
    private static final String HALF = "[00:15.00]one\n[01:10.00]last";
    /** 最後まである歌詞 */
    private static final String FULL = "[00:15.00]one\n[03:20.00]last";

    private LyricsRepository.Result resolveSong(LyricsProvider... order) {
        return LyricsRepository.resolve(store, Arrays.asList(order), "a", "t", SONG_SEC, new FetchToken());
    }

    @Test
    public void completeLyricsFromALowerSourceBeatPartialOnes() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        lrclib.raw = "[00:15.00]half";
        lrclib.partial = true; // 時刻なしの歌詞より行が少ない、と lrclib が判断した
        kugou.raw = "[00:15.00]full";
        LyricsRepository.Result r = resolve(local, lrclib, kugou);
        assertEquals(LyricsSource.KUGOU, r.source);
        assertFalse(store.isPartial(ID));
    }

    @Test
    public void lyricsEndingInTheFirstHalfAreTreatedAsPartial() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        lrclib.raw = HALF; // ソースは途中までと言っていないが、曲の前半で終わっている
        kugou.raw = FULL;
        assertEquals(FULL, resolveSong(local, lrclib, kugou).raw);
    }

    @Test
    public void partialLyricsAreUsedWhenNothingElseHasThem() {
        Fake kugou = new Fake(LyricsSource.KUGOU);
        kugou.raw = "[00:15.00]one";
        kugou.partial = true;
        lrclib.raw = HALF;
        // 途中までどうしなら、先まであるほう
        LyricsRepository.Result r = resolveSong(local, kugou, lrclib);
        assertEquals(HALF, r.raw);
        assertTrue(store.isPartial(SONG_ID));
        // 調べたばかりなので、次はネットワークに問い合わせない
        assertEquals(HALF, resolveSong(local, lrclib, kugou).raw);
        assertEquals(1, lrclib.calls);
        LyricsRepository.Result quick = LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib, kugou), "a", "t", SONG_SEC);
        assertEquals(HALF, quick.raw);
        assertFalse(quick.recheck);
    }

    @Test
    public void partialLyricsAreCheckedAgainWhenSourcesChange() {
        lrclib.raw = HALF;
        resolveSong(local, lrclib);
        Fake kugou = new Fake(LyricsSource.KUGOU);
        kugou.raw = FULL;
        // 探し直す間も、途中までの歌詞をすぐに出す
        assertRecheck(LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib, kugou), "a", "t", SONG_SEC));
        assertEquals(FULL, resolveSong(local, lrclib, kugou).raw);
        assertFalse(store.isPartial(SONG_ID));
    }

    @Test
    public void partialCacheFromBeforeTheCheckIsLookedUpAgain() {
        // 判定を入れる前に保存した、前半だけの歌詞（印が無い）
        store.writeCache(SONG_ID, HALF, LyricsSource.LRCLIB);
        assertRecheck(LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib), "a", "t", SONG_SEC));
        lrclib.raw = FULL;
        assertEquals(FULL, resolveSong(local, lrclib).raw);
        assertEquals(FULL, store.readCache(SONG_ID).raw);
    }

    @Test
    public void partialCacheStaysWhenTheNetworkIsDown() {
        store.writeCache(SONG_ID, HALF, LyricsSource.LRCLIB);
        lrclib.offline = true;
        assertEquals(HALF, resolveSong(local, lrclib).raw);
        // 調べきれていないので、次も探し直す
        assertTrue(store.isPartial(SONG_ID));
        assertRecheck(LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib), "a", "t", SONG_SEC));
    }

    @Test
    public void slowSourcesAreNotWaitedForOncePartialLyricsAreFound() {
        LyricsRepository.partialWaitMs = 200;
        Fake kugou = new Fake(LyricsSource.KUGOU);
        kugou.raw = FULL;
        kugou.delayMs = 5_000;
        lrclib.raw = HALF;
        long start = System.nanoTime();
        LyricsRepository.Result r = resolveSong(local, lrclib, kugou);
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(HALF, r.raw);
        assertTrue("waited " + tookMs + " ms", tookMs < 3_000);
        // KuGou は間に合わなかっただけなので、次に再生したときに探し直す
        assertRecheck(LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib, kugou), "a", "t", SONG_SEC));
    }

    @Test
    public void completeLyricsArrivingInTimeStillWin() {
        LyricsRepository.partialWaitMs = 3_000;
        Fake kugou = new Fake(LyricsSource.KUGOU);
        kugou.raw = FULL;
        kugou.delayMs = 300;
        lrclib.raw = HALF;
        assertEquals(FULL, resolveSong(local, lrclib, kugou).raw);
    }

    @Test
    public void recheckingSavedPartialLyricsDoesNotWaitForSlowSources() {
        LyricsRepository.partialWaitMs = 200;
        store.writeCache(SONG_ID, HALF, LyricsSource.LRCLIB);
        lrclib.delayMs = 5_000;
        lrclib.raw = FULL;
        long start = System.nanoTime();
        LyricsRepository.Result r = resolveSong(local, lrclib);
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(HALF, r.raw);
        assertTrue("waited " + tookMs + " ms", tookMs < 3_000);
    }

    @Test
    public void interruptedSearchIsNotRecordedAsChecked() {
        lrclib.raw = HALF;
        lrclib.incomplete = true; // 前半だけの投稿を見つけたあと、検索の途中で通信が切れた
        assertEquals(HALF, resolveSong(local, lrclib).raw);
        assertTrue(store.isPartial(SONG_ID));
        // 次に再生したときに探し直す
        assertRecheck(LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib), "a", "t", SONG_SEC));
        lrclib.incomplete = false;
        lrclib.raw = FULL;
        assertEquals(FULL, resolveSong(local, lrclib).raw);
    }

    /** 途中までの保存済みの歌詞を、探し直しの印つきで返す。 */
    private static void assertRecheck(LyricsRepository.Result quick) {
        assertNotNull(quick);
        assertEquals(HALF, quick.raw);
        assertTrue(quick.recheck);
    }

    @Test
    public void completeCacheNeedsNoRecheck() {
        store.writeCache(SONG_ID, FULL, LyricsSource.LRCLIB);
        LyricsRepository.Result quick = LyricsRepository.resolveOffline(store,
                Arrays.<LyricsProvider>asList(lrclib), "a", "t", SONG_SEC);
        assertEquals(FULL, quick.raw);
        assertFalse(quick.recheck);
    }

    // ---- resolveOffline: 曲が変わった直後に、待たずに決まる結果 ----

    private LyricsRepository.Result offline(LyricsProvider... order) {
        return LyricsRepository.resolveOffline(store, Arrays.asList(order), "a", "t", 100);
    }

    /** 決まったときは、resolve と同じ結果になる。 */
    private void assertSameAsResolve(LyricsProvider... order) {
        LyricsRepository.Result quick = offline(order);
        LyricsRepository.Result full = resolve(order);
        assertEquals(full.raw, quick.raw);
        assertEquals(full.source, quick.source);
        assertEquals(full.disabled, quick.disabled);
    }

    @Test
    public void offlineUsesManualChoiceAndNoLyrics() {
        store.writeManual(ID, "[00:01.00]mine");
        assertSameAsResolve(local, lrclib);
        store.markNoLyrics(ID);
        assertTrue(offline(local, lrclib).disabled);
        assertSameAsResolve(local, lrclib);
    }

    @Test
    public void offlineUsesCacheWhenNetworkSourceComesFirst() {
        store.writeCache(ID, "[00:01.00]net", LyricsSource.LRCLIB);
        assertEquals("[00:01.00]net", offline(lrclib, local).raw);
        assertSameAsResolve(lrclib, local);
        assertEquals(0, lrclib.calls);
    }

    @Test
    public void offlineWaitsWhenLocalFilesComeFirst() {
        store.writeCache(ID, "[00:01.00]net", LyricsSource.LRCLIB);
        assertNull(offline(local, lrclib));
        local.raw = "[00:01.00]file";
        assertEquals("[00:01.00]file", resolve(local, lrclib).raw);
    }

    @Test
    public void offlineIgnoresCacheFromADisabledSource() {
        store.writeCache(ID, "[00:01.00]net", LyricsSource.LRCLIB);
        Fake kugou = new Fake(LyricsSource.KUGOU);
        assertNull(offline(kugou));
    }

    @Test
    public void offlineUsesPlayerAndLegacyCache() {
        store.writeCache(ID, "[00:01.00]player", LyricsSource.PLAYER);
        assertSameAsResolve(local, lrclib);
        store.writeCache(ID, "[00:01.00]v05", LyricsSource.CACHE);
        assertSameAsResolve(lrclib, local);
        assertNull(offline(local, lrclib));
    }

    @Test
    public void offlineHasNothingWithoutStoredLyrics() {
        assertNull(offline(lrclib, local));
        assertNull(offline());
        store.writeCache(ID, "[00:01.00]old file", LyricsSource.LOCAL);
        assertNull(offline(lrclib, local));
    }
}
