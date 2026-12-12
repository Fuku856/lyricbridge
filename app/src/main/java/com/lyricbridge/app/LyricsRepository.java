package com.lyricbridge.app;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 歌詞の取得順をまとめる。
 *
 * 手動指定 → 有効なソースを設定の順に。自動キャッシュは最初のネットワークのソースの順番が来たときに使うので、
 * あとから .lrc フォルダを足したり順番を変えたりしても、すぐ反映される。
 * プレイヤーがメタデータで渡す歌詞は MediaListener が先に見る（同期で取れるため）。
 */
public final class LyricsRepository {

    private static final String TAG = "LyricBridge";

    /** 曲送りの途中の曲まで問い合わせないよう、通信の前に少し待つ。 */
    static final long NETWORK_DELAY_MS = 500;
    /** これより長いもの（動画やポッドキャスト）は、自動では問い合わせない。 */
    static final long MAX_TRACK_SEC = 20 * 60;

    /** 解決結果。raw が入るのは歌詞が見つかったときだけ。 */
    public static final class Result {
        static final Result NOT_FOUND = new Result(null, "", false, false);
        static final Result FAILED = new Result(null, "", false, true);

        public final String raw;
        public final String source;
        /** ユーザーが「歌詞なし」に指定した */
        public final boolean disabled;
        /** 通信できず、あるかどうか分からない */
        public final boolean failed;

        private Result(String raw, String source, boolean disabled, boolean failed) {
            this.raw = raw;
            this.source = source;
            this.disabled = disabled;
            this.failed = failed;
        }

        static Result found(String raw, String source) {
            return new Result(raw, source, false, false);
        }
    }

    /** 手動検索の結果。 */
    public static final class SearchResult {
        public final List<Candidate> items;
        /** 通信できなかったソースがある */
        public final boolean failed;

        SearchResult(List<Candidate> items, boolean failed) {
            this.items = items;
            this.failed = failed;
        }
    }

    private final Context ctx;
    private final LyricsStore store;

    public LyricsRepository(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.store = new LyricsStore(this.ctx);
    }

    public LyricsStore store() {
        return store;
    }

    /** 有効なソースを設定の順に並べたもの。 */
    private List<LyricsProvider> providers() {
        List<LyricsProvider> out = new ArrayList<>();
        for (String id : Prefs.sourceOrder(ctx)) {
            if (!Prefs.sourceEnabled(ctx, id)) {
                continue;
            }
            LyricsProvider p = create(id);
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    private LyricsProvider create(String id) {
        if (LyricsSource.LRCLIB.equals(id)) {
            return new LrclibProvider();
        }
        if (LyricsSource.LOCAL.equals(id)) {
            return Prefs.localTreeUri(ctx) == null ? null : new LocalLrcProvider(ctx);
        }
        if (LyricsSource.PETIT.equals(id)) {
            return PetitLyricsProvider.configured() ? new PetitLyricsProvider() : null;
        }
        if (LyricsSource.KUGOU.equals(id)) {
            return new KugouProvider();
        }
        if (LyricsSource.LYRICSPLUS.equals(id)) {
            return new LyricsPlusProvider();
        }
        if (LyricsSource.UNISON.equals(id)) {
            return new UnisonProvider();
        }
        return null;
    }

    /** 再生中の曲の歌詞を探す。ネットワークを使うのでバックグラウンドで呼ぶ。 */
    Result resolve(String artist, String title, long durSec, FetchToken token) {
        return resolve(store, providers(), artist, title, durSec, token);
    }

    static Result resolve(LyricsStore store, List<LyricsProvider> providers,
                          String artist, String title, long durSec, FetchToken token) {
        String id = LyricsStore.trackId(artist, title, durSec);
        LyricsStore.Entry manual = store.readManual(id);
        if (manual != null) {
            return new Result(manual.raw, LyricsSource.MANUAL, manual.disabled, false);
        }
        LyricsStore.Entry cached = store.readCache(id);
        if (cached != null && LyricsSource.PLAYER.equals(cached.source)) {
            return Result.found(cached.raw, cached.source);
        }
        boolean failed = false;
        boolean asked = false;
        // 「無い」の記録は、どのソースにも無かったときだけ付ける。
        // 調べたソースの組み合わせも残し、ソースが増えたら調べ直す
        String missKey = missKey(providers);
        boolean miss = store.hasMiss(id, missKey);
        for (LyricsProvider p : providers) {
            try {
                if (LyricsSource.LOCAL.equals(p.id())) {
                    // 端末内のファイルは索引から速く引けるので保存しない（編集や削除もすぐ反映される）。
                    Lookup l = p.fetch(artist, title, durSec, token);
                    if (l.kind == Lookup.Kind.FOUND) {
                        return Result.found(l.raw, p.id());
                    }
                    continue;
                }
                if (cached != null && !LyricsSource.LOCAL.equals(cached.source)) {
                    return Result.found(cached.raw, cached.source);
                }
                if (durSec > MAX_TRACK_SEC || miss) {
                    continue;
                }
                if (!asked) {
                    token.pause(NETWORK_DELAY_MS);
                }
                if (token.isCancelled()) {
                    return Result.FAILED;
                }
                asked = true;
                Lookup l = p.fetch(artist, title, durSec, token);
                if (l.kind == Lookup.Kind.FOUND) {
                    store.writeCache(id, l.raw, p.id());
                    return Result.found(l.raw, p.id());
                }
                if (l.kind == Lookup.Kind.ERROR) {
                    failed = true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "provider " + p.id() + " failed", t);
                failed = true;
            }
        }
        if (asked && !failed && !token.isCancelled()) {
            store.markMiss(id, missKey);
        }
        return failed ? Result.FAILED : Result.NOT_FOUND;
    }

    /** ネットワークのソースの一覧（順番は問わない）。端末内のファイルは毎回見るので含めない。 */
    static String missKey(List<LyricsProvider> providers) {
        java.util.TreeSet<String> ids = new java.util.TreeSet<>();
        for (LyricsProvider p : providers) {
            if (!LyricsSource.LOCAL.equals(p.id())) {
                ids.add(p.id());
            }
        }
        return String.join(",", ids);
    }

    /** 手動検索を待つ上限（全ソース同時に走るので、全体で 1 回分） */
    private static final long SEARCH_TIMEOUT_SEC = 20;

    /** 有効な全ソースを同時に検索する。結果はソースの順に並ぶ。 */
    public SearchResult search(String query) {
        return search(query, null);
    }

    /**
     * @param track 検索語が再生中の曲そのままなら、その曲（アーティストと曲名を分けて使うソースのため）。
     *              利用者が検索語を書き換えたなら null
     */
    public SearchResult search(String query, LyricsProvider.Track track) {
        List<LyricsProvider> ps = providers();
        List<Candidate> out = new ArrayList<>();
        boolean failed = false;
        if (ps.isEmpty()) {
            return new SearchResult(out, false);
        }
        ExecutorService pool = Executors.newFixedThreadPool(ps.size());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SEARCH_TIMEOUT_SEC);
        try {
            List<Future<List<Candidate>>> futures = new ArrayList<>();
            for (LyricsProvider p : ps) {
                Callable<List<Candidate>> task = () -> p.search(query, track);
                futures.add(pool.submit(task));
            }
            for (int k = 0; k < ps.size(); k++) {
                try {
                    long left = Math.max(0L, deadline - System.nanoTime());
                    out.addAll(futures.get(k).get(left, TimeUnit.NANOSECONDS));
                } catch (Throwable t) {
                    futures.get(k).cancel(true);
                    Log.w(TAG, "search " + ps.get(k).id() + " failed", t);
                    failed = true;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return new SearchResult(out, failed);
    }
}
