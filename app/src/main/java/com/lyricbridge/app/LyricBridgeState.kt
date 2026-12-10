package com.lyricbridge.app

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
        )
    }

    @JvmStatic
    fun setLyrics(status: LyricsStatus, source: String) =
        _state.update { it.copy(lyricsStatus = status, source = source) }
}
