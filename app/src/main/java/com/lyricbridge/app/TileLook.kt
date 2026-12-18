package com.lyricbridge.app

import androidx.annotation.StringRes

/** クイック設定タイルの見た目。オンに見せるか（[active]）と、名前の下に出す状態。 */
enum class TileLook(val active: Boolean, @param:StringRes val subtitle: Int) {
    /** 通知へのアクセスがない。押すとアプリを開く */
    SETUP(false, R.string.tile_setup),
    OFF(false, R.string.tile_off),
    ON(true, R.string.tile_on),

    /** オンだが、まだつながっていない。つなぎ直しを頼んだところ */
    CONNECTING(true, R.string.tile_connecting),
    ;

    companion object {
        @JvmStatic
        fun of(enabled: Boolean, access: Boolean, connected: Boolean): TileLook = when {
            !access -> SETUP
            !enabled -> OFF
            connected -> ON
            else -> CONNECTING
        }
    }
}
