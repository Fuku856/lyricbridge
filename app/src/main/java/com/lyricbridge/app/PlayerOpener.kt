package com.lyricbridge.app

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * 再生中のメディアアプリを開く共通処理。
 *
 * プレイヤーの PendingIntent をセッションへそのまま渡すと、作ったのが別のアプリなので
 * Android 14 以降は開かせてもらえないことがある。いったん自分の Activity で受けて、
 * 前面にいる間に再生画面 → プレイヤーの起動画面の順で開く。
 */
object PlayerOpener {
    private const val TAG = "LyricBridge"

    fun hasTarget(fallbackPackage: String? = null): Boolean {
        if (LyricBridgeState.hooks?.playerActivity() != null) return true
        if (!LyricBridgeState.hooks?.playerPackage().isNullOrEmpty()) return true
        if (LyricBridgeState.current().playerPackage.isNotEmpty()) return true
        return !fallbackPackage.isNullOrEmpty()
    }

    fun openPlayer(ctx: Context, fallbackPackage: String? = null): Boolean {
        if (openSessionActivity(ctx)) return true
        val livePkg = LyricBridgeState.hooks?.playerPackage()
            ?.takeIf { it.isNotEmpty() }
            ?: LyricBridgeState.current().playerPackage
        if (openLauncher(ctx, livePkg)) return true
        if (!fallbackPackage.isNullOrEmpty() && fallbackPackage != livePkg) {
            if (openLauncher(ctx, fallbackPackage)) return true
        }
        return false
    }

    private fun openSessionActivity(ctx: Context): Boolean {
        val pi = LyricBridgeState.hooks?.playerActivity() ?: return false
        if (Build.VERSION.SDK_INT >= 31 && !pi.isActivity) return false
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
            pi.send(ctx, 0, null, null, null, null, opts.toBundle())
            true
        } catch (e: PendingIntent.CanceledException) {
            Log.w(TAG, "session activity cancelled", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "session activity denied", e)
            false
        }
    }

    private fun openLauncher(ctx: Context, pkg: String?): Boolean {
        if (pkg.isNullOrEmpty() || pkg == ctx.packageName) return false
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(ctx, launch)
    }

    private fun start(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "start ${i.component}", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "start ${i.component}", e)
        false
    }
}
