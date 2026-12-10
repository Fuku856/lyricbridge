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
    private const val AUTOSTART_DONE = "autostart_done"
    private const val SOURCE_ORDER = "source_order"
    private const val SOURCE_DISABLED = "source_disabled"
    private const val LOCAL_TREE = "local_tree_uri"

    const val SOURCE_LOCAL = "local"
    const val SOURCE_LRCLIB = "lrclib"

    /** 既定の取得順：手元のファイルを先に見る。 */
    @JvmField
    val DEFAULT_SOURCE_ORDER: List<String> = listOf(SOURCE_LOCAL, SOURCE_LRCLIB)

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @JvmStatic
    fun proxyEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(PROXY, true)

    @JvmStatic
    fun setProxyEnabled(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean(PROXY, on).apply()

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

    // ---- セットアップ ----

    @JvmStatic
    fun autostartConfirmed(ctx: Context): Boolean = sp(ctx).getBoolean(AUTOSTART_DONE, false)

    @JvmStatic
    fun setAutostartConfirmed(ctx: Context, done: Boolean) =
        sp(ctx).edit().putBoolean(AUTOSTART_DONE, done).apply()

    // ---- 歌詞ソース ----

    @JvmStatic
    fun sourceOrder(ctx: Context): List<String> {
        val saved = sp(ctx).getString(SOURCE_ORDER, null)
            ?.split(',')?.filter { it in DEFAULT_SOURCE_ORDER }.orEmpty()
        // 保存後に追加されたソースは末尾に足す
        return (saved + DEFAULT_SOURCE_ORDER).distinct()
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
