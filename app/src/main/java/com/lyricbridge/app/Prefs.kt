package com.lyricbridge.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
    private const val SERVICE_ENABLED = "service_enabled"
    private const val TILE_ADDED = "tile_added"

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

    /** Lyric Bridge 全体のオン・オフ。オフの間は歌詞を探さず、通知もロック画面への公開もしない。 */
    @JvmStatic
    fun serviceEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(SERVICE_ENABLED, true)

    @Volatile
    private var enabledFlow: MutableStateFlow<Boolean>? = null

    private fun enabledFlow(ctx: Context): MutableStateFlow<Boolean> =
        enabledFlow ?: synchronized(this) {
            enabledFlow ?: MutableStateFlow(serviceEnabled(ctx)).also { enabledFlow = it }
        }

    /** [serviceEnabled] の変化。タイルで切り替えたとき、開いている画面にも反映するため。 */
    @JvmStatic
    fun serviceEnabledFlow(ctx: Context): StateFlow<Boolean> = enabledFlow(ctx)

    /** 切り替えは [ServiceGuard.setEnabled] から行う。リスナーの付け外しも要るため。 */
    @JvmStatic
    fun setServiceEnabled(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(SERVICE_ENABLED, on).apply()
        enabledFlow(ctx).value = on
    }

    @Volatile
    private var tileFlow: MutableStateFlow<Boolean>? = null

    private fun tileFlow(ctx: Context): MutableStateFlow<Boolean> =
        tileFlow ?: synchronized(this) {
            tileFlow ?: MutableStateFlow(sp(ctx).getBoolean(TILE_ADDED, false)).also { tileFlow = it }
        }

    /**
     * タイルがコントロールパネルにあるか。システムに聞く方法はないので、
     * 足された・外されたという知らせと、追加を頼んだときの返事を覚えておく。
     * 機種によっては手で外しても外されたという知らせが来ないので、当てにしすぎない。
     */
    fun tileAddedFlow(ctx: Context): StateFlow<Boolean> = tileFlow(ctx)

    fun setTileAdded(ctx: Context, added: Boolean) {
        // パネルを開くたびに呼ばれるので、変わらないときは書かない
        if (tileFlow(ctx).value == added) return
        sp(ctx).edit().putBoolean(TILE_ADDED, added).apply()
        tileFlow(ctx).value = added
    }

    @JvmStatic
    fun proxyEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(PROXY, true)

    @JvmStatic
    fun setProxyEnabled(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean(PROXY, on).apply()

    // ---- 通知 ----

    /** メディア通知をタップしたとき、Lyric Bridge ではなく再生中のアプリを開く。 */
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

    /** 整数を読み書きする先。SharedPreferences の代わりに単体テストでも使えるようにしてある。 */
    interface IntStore {
        fun getInt(key: String, def: Int): Int
        fun putInt(key: String, value: Int)
        fun remove(key: String)
    }

    private fun store(ctx: Context): IntStore {
        val p = sp(ctx)
        return object : IntStore {
            override fun getInt(key: String, def: Int) = p.getInt(key, def)
            override fun putInt(key: String, value: Int) = p.edit().putInt(key, value).apply()
            override fun remove(key: String) = p.edit().remove(key).apply()
        }
    }

    @JvmStatic
    fun clampOffsetMs(ms: Int): Int = ms.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)

    /** 歌詞に掛ける補正の合計。全体 + プレイヤー + 曲。 */
    @JvmStatic
    fun totalOffsetMs(globalMs: Int, playerMs: Int, trackMs: Int): Int = globalMs + playerMs + trackMs

    @JvmStatic
    fun trackOffsetKey(trackId: String): String = TRACK_OFFSET_PREFIX + trackId

    /** プレイヤーの補正の保存キー。パッケージ名が分からなければ null（補正なし）。 */
    @JvmStatic
    fun playerOffsetKey(pkg: String): String? = if (pkg.isEmpty()) null else PLAYER_OFFSET_PREFIX + pkg

    /** 今の曲に掛ける補正の合計。[pkg] はプレイヤーのパッケージ名（不明なら空）。 */
    @JvmStatic
    fun offsetFor(ctx: Context, pkg: String, trackId: String): Int = offsetFrom(store(ctx), pkg, trackId)

    @JvmStatic
    fun offsetFrom(st: IntStore, pkg: String, trackId: String): Int = totalOffsetMs(
        st.getInt(GLOBAL_OFFSET, 0),
        readPlayerOffset(st, pkg),
        st.getInt(trackOffsetKey(trackId), 0),
    )

    @JvmStatic
    fun globalOffsetMs(ctx: Context): Int = sp(ctx).getInt(GLOBAL_OFFSET, 0)

    @JvmStatic
    fun setGlobalOffsetMs(ctx: Context, ms: Int) = sp(ctx).edit().putInt(GLOBAL_OFFSET, ms).apply()

    @JvmStatic
    fun trackOffsetMs(ctx: Context, trackId: String): Int =
        sp(ctx).getInt(trackOffsetKey(trackId), 0)

    @JvmStatic
    fun setTrackOffsetMs(ctx: Context, trackId: String, ms: Int) {
        val e = sp(ctx).edit()
        if (ms == 0) e.remove(trackOffsetKey(trackId)) else e.putInt(trackOffsetKey(trackId), ms)
        e.apply()
    }

    /**
     * プレイヤーごとの補正。再生位置を音の出力の遅れを差し引かずに報告するプレイヤーがあり、
     * ずれはプレイヤーごとに違うので、パッケージ名ごとに持つ。初期値は全プレイヤー 0。
     */
    @JvmStatic
    fun playerOffsetMs(ctx: Context, pkg: String): Int = readPlayerOffset(store(ctx), pkg)

    @JvmStatic
    fun setPlayerOffsetMs(ctx: Context, pkg: String, ms: Int) = writePlayerOffset(store(ctx), pkg, ms)

    @JvmStatic
    fun readPlayerOffset(st: IntStore, pkg: String): Int {
        val key = playerOffsetKey(pkg) ?: return 0
        return st.getInt(key, 0)
    }

    /** ±10 秒で切って保存する。0 ならキーを消す。パッケージ名が空なら何もしない。 */
    @JvmStatic
    fun writePlayerOffset(st: IntStore, pkg: String, ms: Int) {
        val key = playerOffsetKey(pkg) ?: return
        val v = clampOffsetMs(ms)
        if (v == 0) st.remove(key) else st.putInt(key, v)
    }

    /** 補正を入れたプレイヤー（パッケージ名 → ms）。設定画面の一覧用。 */
    @JvmStatic
    fun playerOffsets(ctx: Context): Map<String, Int> = playerOffsetsIn(sp(ctx).all)

    /** 保存されている値のうち、プレイヤーの補正（0 以外）だけを取り出す。 */
    @JvmStatic
    fun playerOffsetsIn(all: Map<String, *>): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for ((k, v) in all) {
            if (!k.startsWith(PLAYER_OFFSET_PREFIX) || v !is Int || v == 0) continue
            val pkg = k.substring(PLAYER_OFFSET_PREFIX.length)
            if (pkg.isNotEmpty()) out[pkg] = v
        }
        return out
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
