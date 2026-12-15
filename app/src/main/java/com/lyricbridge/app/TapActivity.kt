package com.lyricbridge.app

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log

/**
 * 代理セッション（メディア通知・ライブ通知）のタップを受けて、再生中のアプリを開く。画面は出さない。
 *
 * プレイヤーの PendingIntent をセッションへそのまま渡すと、作ったのが別のアプリなので
 * Android 14 以降は開かせてもらえないことがある。いったんこちらで受けて、前面にいる間に開く。
 * 開き先はタップした時点で決めるので、プレイヤーが後から再生画面を用意しても拾える。
 * 再生画面 → プレイヤーの起動画面 → Lyric Bridge の順に試す。
 */
class TapActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Theme.NoDisplay なので onResume までに閉じる
        if (!openSessionActivity() && !openLauncher(intent.getStringExtra(EXTRA_PACKAGE))) {
            openSelf()
        }
        finish()
    }

    private fun openSessionActivity(): Boolean {
        val pi = LyricBridgeState.hooks?.playerActivity() ?: return false
        val opts = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 36) {
            opts.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS,
            )
        } else if (Build.VERSION.SDK_INT >= 34) {
            // 14 以降は、送る側が許可を渡すと言わないと、他のアプリの画面を開けない
            @Suppress("DEPRECATION")
            opts.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }
        return try {
            pi.send(this, 0, null, null, null, null, opts.toBundle())
            true
        } catch (e: PendingIntent.CanceledException) {
            Log.w(TAG, "session activity cancelled", e)
            false
        }
    }

    private fun openLauncher(pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(launch)
    }

    private fun openSelf() {
        start(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private fun start(i: Intent): Boolean = try {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "start ${i.component}", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "start ${i.component}", e)
        false
    }

    companion object {
        private const val TAG = "LyricBridge"

        /** タップした時点のプレイヤー。サービスが止まっていても起動画面は開けるように渡しておく。 */
        const val EXTRA_PACKAGE = "pkg"
    }
}
