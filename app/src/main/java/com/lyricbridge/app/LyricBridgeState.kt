package com.lyricbridge.app

import android.app.PendingIntent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 歌詞の状態。 */
enum class LyricsStatus {
    /** プレイヤーが見つからない */
    IDLE,
    SEARCHING,
    FOUND,
    NOT_FOUND,

    /** 通信できず、あるかどうか分からない。しばらくして探し直す */
    ERROR,

    /** ユーザーが「この曲は歌詞なし」に指定した */
    DISABLED,
}

/** 再生位置の基準。毎秒流す代わりに、ある時点の位置と速度だけを渡して画面側で計算する。 */
data class PlaybackAnchor(
    val positionMs: Long = 0L,
    /** [positionMs] だった時刻（elapsedRealtime）。 */
    val atMs: Long = 0L,
    /** 停止中は 0。 */
    val speed: Float = 0f,
) {
    fun positionAt(nowMs: Long): Long = positionMs + ((nowMs - atMs) * speed).toLong()
}

/** サービスから画面へ見せる状態。サービスと画面は同じプロセスで動く。 */
data class ServiceState(
    val connected: Boolean = false,
    val playerPackage: String = "",
    val title: String = "",
    val artist: String = "",
    val durationMs: Long = 0L,
    val lyricsStatus: LyricsStatus = LyricsStatus.IDLE,
    /** 歌詞の取得元。[LyricsSource] の定数。 */
    val source: String = "",
    /** 曲のキャッシュ用 ID。タイミング補正の保存キーにも使う。 */
    val trackId: String = "",
    /** 表示中の歌詞。[appliedOffsetMs] のタイミング補正を掛けたあとの時刻。 */
    val lines: List<Lrc.Line> = emptyList(),
    val appliedOffsetMs: Int = 0,
    val playback: PlaybackAnchor = PlaybackAnchor(),
) {
    val hasTrack: Boolean get() = title.isNotEmpty()
}

/** 画面からサービスへの依頼。サービスが動いている間だけ登録される。 */
interface ServiceHooks {
    /** 歌詞を取り直す（手動指定の反映など）。 */
    fun reloadLyrics()

    /** タイミング補正を掛け直す（取り直しはしない）。 */
    fun reapplyOffset()

    /** 対象アプリの除外や公開のオン・オフを反映するために、セッションを選び直す。 */
    fun refreshSessions()

    /** 再生中のプレイヤーが用意した画面（ふつうは再生画面）。なければ null。 */
    fun playerActivity(): PendingIntent?

    /** 再生中のプレイヤーのパッケージ名。見つからなければ null。 */
    fun playerPackage(): String?
}

object LyricBridgeState {
    private val _state = MutableStateFlow(ServiceState())
    val state: StateFlow<ServiceState> = _state.asStateFlow()

    @JvmStatic
    @Volatile
    var hooks: ServiceHooks? = null

    @JvmStatic
    fun current(): ServiceState = _state.value

    @JvmStatic
    fun setConnected(connected: Boolean) = _state.update { it.copy(connected = connected) }

    @JvmStatic
    fun setTrack(pkg: String, title: String, artist: String, durationMs: Long, trackId: String) =
        _state.update {
            it.copy(
                playerPackage = pkg,
                title = title,
                artist = artist,
                durationMs = durationMs,
                trackId = trackId,
            )
        }

    @JvmStatic
    fun clearTrack() = _state.update {
        it.copy(
            playerPackage = "",
            title = "",
            artist = "",
            durationMs = 0L,
            trackId = "",
            lyricsStatus = LyricsStatus.IDLE,
            source = "",
            lines = emptyList(),
            playback = PlaybackAnchor(),
        )
    }

    @JvmStatic
    fun setLyrics(status: LyricsStatus, source: String) =
        _state.update { it.copy(lyricsStatus = status, source = source, lines = emptyList()) }

    @JvmStatic
    fun setLines(source: String, lines: List<Lrc.Line>, appliedOffsetMs: Int) =
        _state.update {
            it.copy(
                lyricsStatus = LyricsStatus.FOUND,
                source = source,
                lines = lines,
                appliedOffsetMs = appliedOffsetMs,
            )
        }

    @JvmStatic
    fun setPlayback(positionMs: Long, atMs: Long, speed: Float) =
        _state.update { it.copy(playback = PlaybackAnchor(positionMs, atMs, speed)) }
}
