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

    /** 解決結果。disabled のときは raw が null。 */
    public static final class Result {
        public final String raw;
        public final String source;
        public final boolean disabled;

        Result(String raw, String source, boolean disabled) {
            this.raw = raw;
            this.source = source;
            this.disabled = disabled;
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
    public List<LyricsProvider> providers() {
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

    /** 再生中の曲の歌詞を探す。見つからなければ null。ネットワークを使うのでバックグラウンドで。 */
    public Result resolve(String artist, String title, long durSec) {
        return resolve(store, providers(), artist, title, durSec);
    }

    static Result resolve(LyricsStore store, List<LyricsProvider> providers,
                          String artist, String title, long durSec) {
        String id = LyricsStore.trackId(artist, title, durSec);
        LyricsStore.Entry manual = store.readManual(id);
        if (manual != null) {
            return new Result(manual.raw, LyricsSource.MANUAL, manual.disabled);
        }
        LyricsStore.Entry cached = store.readCache(id);
        if (cached != null && LyricsSource.PLAYER.equals(cached.source)) {
            return new Result(cached.raw, cached.source, false);
        }
        for (LyricsProvider p : providers) {
            // 端末内のファイルは索引から速く引けるので保存しない（編集や削除もすぐ反映される）。
            boolean local = LyricsSource.LOCAL.equals(p.id());
            if (!local && cached != null && !LyricsSource.LOCAL.equals(cached.source)) {
                return new Result(cached.raw, cached.source, false);
            }
            try {
                String raw = p.fetch(artist, title, durSec);
                if (raw != null && !raw.trim().isEmpty()) {
                    if (!local) {
                        store.writeCache(id, raw, p.id());
                    }
                    return new Result(raw, p.id(), false);
                }
            } catch (Throwable t) {
                Log.w(TAG, "provider " + p.id() + " failed", t);
            }
        }
        return null;
    }

    /** 有効な全ソースをまとめて検索する。 */
    public List<Candidate> search(String query) {
        List<Candidate> out = new ArrayList<>();
        for (LyricsProvider p : providers()) {
            try {
                out.addAll(p.search(query));
            } catch (Throwable t) {
                Log.w(TAG, "search " + p.id() + " failed", t);
            }
        }
        return out;
    }
}
