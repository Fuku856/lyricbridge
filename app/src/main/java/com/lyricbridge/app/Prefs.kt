package com.lyricbridge.app

import android.content.Context
import android.content.SharedPreferences

/**
 * アプリ設定。サービス（Java）からも読むので @JvmStatic で公開する。
 * ファイル名 "cfg" と "proxy" キーは v0.5 から引き継いでいる。
 */
object Prefs {
    private const val FILE = "cfg"

    private const val PROXY = "proxy"
    private const val EXCLUDED = "excluded_pkgs"
    private const val SEEN = "seen_pkgs"
    private const val GLOBAL_OFFSET = "global_offset_ms"
    private const val TRACK_OFFSET_PREFIX = "off_"
    private const val PLAYER_OFFSET_PREFIX = "player_off_"
    private const val AUTOSTART_DONE = "autostart_done"
    private const val SOURCE_ORDER = "source_order"
    private const val SOURCE_DISABLED = "source_disabled"
    private const val LOCAL_TREE = "local_tree_uri"
    private const val NOTIF_TAP_PLAYER = "notif_tap_player"

    const val SOURCE_LOCAL = "local"
    const val SOURCE_LRCLIB = "lrclib"
    const val SOURCE_PETIT = "petitlyrics"
    const val SOURCE_KUGOU = "kugou"
    const val SOURCE_LYRICSPLUS = "lyricsplus"
    const val SOURCE_UNISON = "unison"

    /**
     * 既定の取得順：手元のファイル → 日本の曲に強いもの → 公開 DB。
     * プチリリは clientAppId がビルドに入っていないと飛ばされる。
     */
    @JvmField
    val DEFAULT_SOURCE_ORDER: List<String> = listOf(
        SOURCE_LOCAL, SOURCE_PETIT, SOURCE_KUGOU, SOURCE_LYRICSPLUS, SOURCE_UNISON, SOURCE_LRCLIB,
    )

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @JvmStatic
    fun proxyEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(PROXY, true)

    @JvmStatic
    fun setProxyEnabled(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean(PROXY, on).apply()

    // ---- 通知 ----

    /** 通知をタップしたとき、Lyric Bridge ではなく再生中のアプリを開く。 */
    @JvmStatic
    fun notifTapOpensPlayer(ctx: Context): Boolean = sp(ctx).getBoolean(NOTIF_TAP_PLAYER, false)

    @JvmStatic
    fun setNotifTapOpensPlayer(ctx: Context, on: Boolean) =
        sp(ctx).edit().putBoolean(NOTIF_TAP_PLAYER, on).apply()

    // ---- 対象アプリ ----

    @JvmStatic
    fun excludedPackages(ctx: Context): Set<String> =
        sp(ctx).getStringSet(EXCLUDED, emptySet())!!.toSet()

    @JvmStatic
    fun setExcluded(ctx: Context, pkg: String, excluded: Boolean) {
        val cur = excludedPackages(ctx).toMutableSet()
        if (excluded) cur.add(pkg) else cur.remove(pkg)
        sp(ctx).edit().putStringSet(EXCLUDED, cur).apply()
    }

    @JvmStatic
    fun seenPackages(ctx: Context): Set<String> =
        sp(ctx).getStringSet(SEEN, emptySet())!!.toSet()

    /** メディアセッションを出したアプリを記録する（設定の「対象アプリ」一覧用）。 */
    @JvmStatic
    fun addSeenPackage(ctx: Context, pkg: String) {
        val cur = seenPackages(ctx)
        if (pkg in cur) return
        sp(ctx).edit().putStringSet(SEEN, cur + pkg).apply()
    }

    // ---- タイミング補正 ----

    /** 補正それぞれ（全体・プレイヤー・曲）の上限。画面のステッパーと同じ ±10 秒。 */
    const val MAX_OFFSET_MS = 10_000

    /** 歌詞に掛ける補正の合計。全体 + プレイヤー + 曲。 */
    @JvmStatic
    fun totalOffsetMs(globalMs: Int, playerMs: Int, trackMs: Int): Int = globalMs + playerMs + trackMs

    /** 今の曲に掛ける補正の合計。[pkg] はプレイヤーのパッケージ名（不明なら空）。 */
    @JvmStatic
    fun offsetFor(ctx: Context, pkg: String, trackId: String): Int =
        totalOffsetMs(globalOffsetMs(ctx), playerOffsetMs(ctx, pkg), trackOffsetMs(ctx, trackId))

    @JvmStatic
    fun globalOffsetMs(ctx: Context): Int = sp(ctx).getInt(GLOBAL_OFFSET, 0)

    @JvmStatic
    fun setGlobalOffsetMs(ctx: Context, ms: Int) = sp(ctx).edit().putInt(GLOBAL_OFFSET, ms).apply()

    @JvmStatic
    fun trackOffsetMs(ctx: Context, trackId: String): Int =
        sp(ctx).getInt(TRACK_OFFSET_PREFIX + trackId, 0)

    @JvmStatic
    fun setTrackOffsetMs(ctx: Context, trackId: String, ms: Int) {
        val e = sp(ctx).edit()
        if (ms == 0) e.remove(TRACK_OFFSET_PREFIX + trackId) else e.putInt(TRACK_OFFSET_PREFIX + trackId, ms)
        e.apply()
    }

    /**
     * プレイヤーごとの補正。再生位置を音の出力の遅れを差し引かずに報告するプレイヤーがあり、
     * ずれはプレイヤーごとに違うので、パッケージ名ごとに持つ。初期値は全プレイヤー 0。
     */
    @JvmStatic
    fun playerOffsetMs(ctx: Context, pkg: String): Int =
        if (pkg.isEmpty()) 0 else sp(ctx).getInt(PLAYER_OFFSET_PREFIX + pkg, 0)

    @JvmStatic
    fun setPlayerOffsetMs(ctx: Context, pkg: String, ms: Int) {
        if (pkg.isEmpty()) return
        val v = ms.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        val e = sp(ctx).edit()
        if (v == 0) e.remove(PLAYER_OFFSET_PREFIX + pkg) else e.putInt(PLAYER_OFFSET_PREFIX + pkg, v)
        e.apply()
    }

    // ---- セットアップ ----

    @JvmStatic
    fun autostartConfirmed(ctx: Context): Boolean = sp(ctx).getBoolean(AUTOSTART_DONE, false)

    @JvmStatic
    fun setAutostartConfirmed(ctx: Context, done: Boolean) =
        sp(ctx).edit().putBoolean(AUTOSTART_DONE, done).apply()

    // ---- 歌詞ソース ----

    @JvmStatic
    fun sourceOrder(ctx: Context): List<String> =
        mergeOrder(sp(ctx).getString(SOURCE_ORDER, null)?.split(',').orEmpty(), DEFAULT_SOURCE_ORDER)

    /**
     * 保存済みの並びに、保存後に増えたソースを足す。
     * 新しいソースは既定の並びで直後にあるソースの前に入れる（lrclib より前に来るように）。
     */
    @JvmStatic
    fun mergeOrder(saved: List<String>, defaults: List<String>): List<String> {
        val out = saved.filter { it in defaults }.distinct().toMutableList()
        if (out.isEmpty()) return defaults
        defaults.forEachIndexed { i, id ->
            if (id in out) return@forEachIndexed
            val next = defaults.drop(i + 1).firstOrNull { it in out }
            if (next == null) out.add(id) else out.add(out.indexOf(next), id)
        }
        return out
    }

    @JvmStatic
    fun setSourceOrder(ctx: Context, order: List<String>) =
        sp(ctx).edit().putString(SOURCE_ORDER, order.joinToString(",")).apply()

    @JvmStatic
    fun sourceEnabled(ctx: Context, id: String): Boolean =
        id !in sp(ctx).getStringSet(SOURCE_DISABLED, emptySet())!!

    @JvmStatic
    fun setSourceEnabled(ctx: Context, id: String, on: Boolean) {
        val cur = sp(ctx).getStringSet(SOURCE_DISABLED, emptySet())!!.toMutableSet()
        if (on) cur.remove(id) else cur.add(id)
        sp(ctx).edit().putStringSet(SOURCE_DISABLED, cur).apply()
    }

    @JvmStatic
    fun localTreeUri(ctx: Context): String? = sp(ctx).getString(LOCAL_TREE, null)

    @JvmStatic
    fun setLocalTreeUri(ctx: Context, uri: String?) {
        val e = sp(ctx).edit()
        if (uri == null) e.remove(LOCAL_TREE) else e.putString(LOCAL_TREE, uri)
        e.apply()
    }
}
