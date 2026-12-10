package com.lyricbridge.app;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌詞の取得順をまとめる。
 *
 * 手動指定 → 有効なソースを設定の順に。自動キャッシュは lrclib の順番が来たときに使うので、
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
                if (durSec > MAX_TRACK_SEC || store.hasMiss(id)) {
                    continue;
                }
                token.pause(NETWORK_DELAY_MS);
                if (token.isCancelled()) {
                    return Result.FAILED;
                }
                Lookup l = p.fetch(artist, title, durSec, token);
                if (l.kind == Lookup.Kind.FOUND) {
                    store.writeCache(id, l.raw, p.id());
                    return Result.found(l.raw, p.id());
                }
                if (l.kind == Lookup.Kind.NOT_FOUND) {
                    store.markMiss(id);
                } else {
                    failed = true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "provider " + p.id() + " failed", t);
                failed = true;
            }
        }
        return failed ? Result.FAILED : Result.NOT_FOUND;
    }

    /** 有効な全ソースをまとめて検索する。 */
    public SearchResult search(String query) {
        List<Candidate> out = new ArrayList<>();
        boolean failed = false;
        for (LyricsProvider p : providers()) {
            try {
                out.addAll(p.search(query));
            } catch (Throwable t) {
                Log.w(TAG, "search " + p.id() + " failed", t);
                failed = true;
            }
        }
        return new SearchResult(out, failed);
    }
}
