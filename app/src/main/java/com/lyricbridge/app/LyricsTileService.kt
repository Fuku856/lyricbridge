package com.lyricbridge.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * コントロールパネルのタイル。押すと Lyric Bridge 全体をオン・オフする。
 *
 * ACTIVE_TILE にはしない。システムはパネルを開いたときだけこのサービスを起こすので、
 * それ以外の時間は何も動かない。パネルを開いたついでに、切れたままのサービスをつなぎ直す
 * （しばらくアプリを開かないと定期ジョブがほとんど走らず、ほかに起きるきっかけがない）。
 */
class LyricsTileService : TileService() {
    /** パネルが開いている間だけ、接続とオン・オフの変化を見てタイルを描き直す。 */
    private var scope: CoroutineScope? = null

    /** 設定の「追加」の行に、追加済みかどうかを出すために覚えておく。 */
    override fun onTileAdded() {
        super.onTileAdded()
        Prefs.setTileAdded(this, true)
    }

    /** 機種によっては、手で外してもこれが呼ばれない。そのときは設定の行から追加し直してもらう。 */
    override fun onTileRemoved() {
        Prefs.setTileAdded(this, false)
        super.onTileRemoved()
    }

    override fun onStartListening() {
        super.onStartListening()
        // パネルに出ているのだから追加されている。外したという知らせを取りこぼしたあと足し直したときも、ここで直る
        Prefs.setTileAdded(this, true)
        scope?.cancel()
        scope = MainScope().also { s ->
            s.launch {
                LyricBridgeState.state.map { it.connected }.distinctUntilChanged()
                    .combine(Prefs.serviceEnabledFlow(this@LyricsTileService)) { _, _ -> }
                    .collect { update() }
            }
        }
        ServiceGuard.checkFromPanel(this)
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (!ServiceGuard.hasAccess(this)) {
            if (isLocked) unlockAndRun { openApp() } else openApp()
            return
        }
        ServiceGuard.setEnabled(this, !Prefs.serviceEnabled(this))
        update()
    }

    /** セットアップを済ませてもらうために、アプリを開いてパネルを閉じる。Intent 版は 13 以下でだけ使う。 */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(i)
            }
        } catch (e: Exception) {
            android.util.Log.w("LyricBridge", "tile openApp", e)
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        val look = TileLook.of(
            Prefs.serviceEnabled(this),
            ServiceGuard.hasAccess(this),
            LyricBridgeState.current().connected,
        )
        tile.state = if (look.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        val sub = getString(look.subtitle)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = sub
        tile.contentDescription = getString(R.string.tile_label) + ", " + sub
        tile.updateTile()
    }
}
