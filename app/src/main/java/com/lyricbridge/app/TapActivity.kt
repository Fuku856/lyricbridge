package com.lyricbridge.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * 代理セッション（メディア通知・ライブ通知）のタップを受けて、再生中のアプリを開く。画面は出さない。
 *
 * 実際の起動処理は [PlayerOpener] に集約し、再生画面 → プレイヤーの起動画面 → Lyric Bridge の順に試す。
 */
class TapActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Theme.NoDisplay なので onResume までに閉じる
        val fallbackPkg = intent.getStringExtra(EXTRA_PACKAGE)
        val opened = PlayerOpener.openPlayer(this, fallbackPkg)
        Log.i(TAG, "TapActivity opened=$opened fallbackPkg=$fallbackPkg")
        if (!opened) {
            openSelf()
        }
        finish()
    }

    private fun openSelf() {
        val self = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MediaListener.EXTRA_FROM_NOTIFICATION, true)
        try {
            startActivity(self)
        } catch (e: RuntimeException) {
            Log.w(TAG, "openSelf", e)
        }
    }

    companion object {
        private const val TAG = "LyricBridge"

        /** タップした時点のプレイヤー。サービスが止まっていても起動画面は開けるように渡しておく。 */
        const val EXTRA_PACKAGE = "pkg"
    }
}
