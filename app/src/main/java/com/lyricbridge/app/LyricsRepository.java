package com.lyricbridge.app;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
        static final Result NOT_FOUND = new Result(null, "", false, false, false);
        static final Result FAILED = new Result(null, "", false, true, false);

        public final String raw;
        public final String source;
        /** ユーザーが「歌詞なし」に指定した */
        public final boolean disabled;
        /** 通信できず、あるかどうか分からない */
        public final boolean failed;
        /**
         * 途中までの保存済みの歌詞。いまはこれを出し、裏で resolve を呼んで全部そろった歌詞を探し直す
         * （resolveOffline だけが立てる）。
         */
        public final boolean recheck;

        private Result(String raw, String source, boolean disabled, boolean failed, boolean recheck) {
            this.raw = raw;
            this.source = source;
            this.disabled = disabled;
            this.failed = failed;
            this.recheck = recheck;
        }

        static Result found(String raw, String source) {
            return new Result(raw, source, false, false, false);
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

    /**
     * ネットワークも端末内のフォルダも使わずに決まる結果（手動の指定と、保存済みの歌詞）。
     * resolve と同じ結果になるときだけ返し、決まらなければ null。ファイルを 1〜2 個読むだけなので、
     * 曲が変わった直後にメインスレッドから呼んでよい。
     */
    Result resolveOffline(String artist, String title, long durSec) {
        return resolveOffline(store, providers(), artist, title, durSec);
    }

    static Result resolveOffline(LyricsStore store, List<LyricsProvider> providers,
                                 String artist, String title, long durSec) {
        String id = LyricsStore.trackId(artist, title, durSec);
        LyricsStore.Entry manual = store.readManual(id);
        if (manual != null) {
            return new Result(manual.raw, LyricsSource.MANUAL, manual.disabled, false, false);
        }
        LyricsStore.Entry cached = store.readCache(id);
        if (cached != null && LyricsSource.PLAYER.equals(cached.source)) {
            return Result.found(cached.raw, cached.source);
        }
        // resolve は先頭から順に見て、端末内のファイルより後ろで初めて保存済みの歌詞を使う。
        // 先頭が端末内のファイルなら、そちらで見つかるかもしれないので決められない
        if (providers.isEmpty() || LyricsSource.LOCAL.equals(providers.get(0).id())
                || !cacheUsable(cached, providers)) {
            return null;
        }
        // 途中までの歌詞は、探し直しを待たずに出す（ソースが遅いと、保存済みなのに長く何も出ない）。
        // resolve がもっと先まである歌詞を見つけたら差し替える
        boolean recheck = needsRecheck(store, id, cached, durSec, missKey(providers));
        return new Result(cached.raw, cached.source, false, false, recheck);
    }

    /**
     * 保存済みの歌詞が途中までしかなく、全部そろった歌詞を探し直す時期か。
     * 印（id.partial）の無い途中までの歌詞は、この判定より前に保存されたもの。
     */
    private static boolean needsRecheck(LyricsStore store, String id, LyricsStore.Entry cached,
                                        long durSec, String missKey) {
        if (cached == null || cached.raw == null) {
            return false;
        }
        boolean partial = store.isPartial(id) || Lrc.endsEarly(cached.raw, durSec);
        return partial && !store.partialChecked(id, missKey);
    }

    /** 保存済みの歌詞は、取得元のソースが今も有効なときだけ使う（無効にしたソースの歌詞を出し続けない）。 */
    private static boolean cacheUsable(LyricsStore.Entry cached, List<LyricsProvider> providers) {
        return cached != null && !LyricsSource.LOCAL.equals(cached.source)
                && (LyricsSource.CACHE.equals(cached.source) || hasProvider(providers, cached.source));
    }

    static Result resolve(LyricsStore store, List<LyricsProvider> providers,
                          String artist, String title, long durSec, FetchToken token) {
        String id = LyricsStore.trackId(artist, title, durSec);
        LyricsStore.Entry manual = store.readManual(id);
        if (manual != null) {
            return new Result(manual.raw, LyricsSource.MANUAL, manual.disabled, false, false);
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
        boolean cacheUsable = cacheUsable(cached, providers);
        // 途中までしかない歌詞。全部そろった歌詞がどのソースにも無ければ、これを使う。
        // 保存済みの歌詞が途中までなら、それを控えにして探し直す
        Lookup partial = null;
        String partialSource = null;
        if (cacheUsable && needsRecheck(store, id, cached, durSec, missKey)) {
            cacheUsable = false;
            partial = Lookup.partial(cached.raw);
            partialSource = cached.source;
        }
        boolean networkAllowed = !cacheUsable && durSec <= MAX_TRACK_SEC && !miss;
        // ネットワークのソースには同時に問い合わせ、結果は設定の順に見る
        Map<LyricsProvider, Pending> pending = null;
        long deadline = 0;
        try {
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
                    if (cacheUsable) {
                        return Result.found(cached.raw, cached.source);
                    }
                    if (!networkAllowed) {
                        continue;
                    }
                    if (pending == null) {
                        token.pause(NETWORK_DELAY_MS);
                        if (token.isCancelled()) {
                            return Result.FAILED;
                        }
                        pending = startAll(providers, artist, title, durSec, token);
                        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(FETCH_TIMEOUT_SEC);
                        if (partial != null) {
                            deadline = partialDeadline(deadline);
                        }
                        asked = true;
                    }
                    Lookup l = pending.get(p).await(p.id(), deadline);
                    if (token.isCancelled()) {
                        return Result.FAILED;
                    }
                    if (l.kind == Lookup.Kind.FOUND && !l.partial && !Lrc.endsEarly(l.raw, durSec)) {
                        store.writeCache(id, l.raw, p.id(), new LyricsStore.Track(artist, title, durSec));
                        return Result.found(l.raw, p.id());
                    }
                    if (l.kind == Lookup.Kind.FOUND) {
                        // 途中まで。後ろのソースに全部そろった歌詞があればそちらを使う。
                        // 途中までどうしなら、先まであるほう
                        if (partial == null) {
                            deadline = partialDeadline(deadline);
                        }
                        if (partial == null || Lrc.lastLyricMs(l.raw) > Lrc.lastLyricMs(partial.raw)) {
                            partial = l;
                            partialSource = p.id();
                        }
                        if (l.incomplete) {
                            failed = true; // このソースは探しきれていない。「調べ終えた」と記録しない
                        }
                    } else if (l.kind == Lookup.Kind.ERROR) {
                        failed = true;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "provider " + p.id() + " failed", t);
                    failed = true;
                }
            }
        } finally {
            // 見つかった・曲が変わったなら、まだ走っているソースは残りのリクエストを送らない
            if (pending != null) {
                for (Pending x : pending.values()) {
                    x.token.cancel();
                }
            }
        }
        if (partial != null && !token.isCancelled()) {
            // 調べきれなかったソースがあれば、次に再生したときにもう一度探す（印は残し、調べたソースは空にする）
            store.writePartialCache(id, partial.raw, partialSource, failed ? "" : missKey,
                    new LyricsStore.Track(artist, title, durSec));
            return Result.found(partial.raw, partialSource);
        }
        if (asked && !failed && !token.isCancelled()) {
            store.markMiss(id, missKey);
        }
        return failed ? Result.FAILED : Result.NOT_FOUND;
    }

    /** 1 つのソースへの問い合わせ。 */
    private static final class Pending {
        final FetchToken token;
        final Future<Lookup> future;

        Pending(FetchToken token, Future<Lookup> future) {
            this.token = token;
            this.future = future;
        }

        Lookup await(String id, long deadline) {
            try {
                return future.get(Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Lookup.ERROR;
            } catch (Throwable t) {
                Log.w(TAG, "provider " + id + " failed", t);
                token.cancel();
                return Lookup.ERROR;
            }
        }
    }

    /**
     * 自動取得を待つ上限（全ソース同時に走るので、全体で 1 回分）。各ソースは自分のタイムアウトと
     * リクエスト数の上限を持つので念のため。いちばん長くかかりうる KuGou（8 回 ×（接続 6 秒 + 読み込み 6 秒）
     * = 96 秒）より長くして、遅いだけのソースを「通信できない」にしない
     */
    private static final long FETCH_TIMEOUT_SEC = 100;

    /**
     * 途中までの歌詞が手元にあるとき、残りのソースを待つ上限。全部そろった歌詞を探すために、
     * 遅いソース（KuGou は最長 96 秒）を待って歌詞を出さないままにはしない。間に合わなかったソースは
     * 「通信できない」と同じ扱いで、次に再生したときに探し直す
     */
    static long partialWaitMs = 8_000;

    /** 途中までの歌詞が見つかったあとの待ちの期限。 */
    private static long partialDeadline(long deadline) {
        return Math.min(deadline, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(partialWaitMs));
    }

    private static final ExecutorService FETCH_POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "LyricBridge-fetch");
        t.setDaemon(true);
        return t;
    });

    private static Map<LyricsProvider, Pending> startAll(List<LyricsProvider> providers, String artist,
                                                         String title, long durSec, FetchToken token) {
        Map<LyricsProvider, Pending> out = new IdentityHashMap<>();
        for (LyricsProvider p : providers) {
            if (LyricsSource.LOCAL.equals(p.id())) {
                continue;
            }
            FetchToken own = new FetchToken(token);
            Callable<Lookup> task = () -> p.fetch(artist, title, durSec, own);
            out.put(p, new Pending(own, FETCH_POOL.submit(task)));
        }
        return out;
    }

    private static boolean hasProvider(List<LyricsProvider> providers, String id) {
        for (LyricsProvider p : providers) {
            if (p.id().equals(id)) {
                return true;
            }
        }
        return false;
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
