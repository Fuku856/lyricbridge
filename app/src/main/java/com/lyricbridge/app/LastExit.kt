package com.lyricbridge.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes

/** 前回アプリのプロセスが終わった時刻と理由。サービスが切れる原因を知る手がかりになる。 */
class LastExit(val atMs: Long, @param:StringRes val reason: Int, val detail: String) {
    companion object {
        /** Android 11 未満と、記録がないときは null。 */
        fun read(ctx: Context): LastExit? {
            if (Build.VERSION.SDK_INT < 30) return null
            val info = try {
                ctx.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(ctx.packageName, 0, 1)
                    .firstOrNull()
            } catch (_: Exception) {
                null
            } ?: return null
            val reason = when (info.reason) {
                ApplicationExitInfo.REASON_LOW_MEMORY -> R.string.exit_low_memory
                ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_ANR,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
                -> R.string.exit_crash
                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_USER_STOPPED,
                -> R.string.exit_stopped
                ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                -> R.string.exit_updated
                ApplicationExitInfo.REASON_SIGNALED,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                ApplicationExitInfo.REASON_FREEZER,
                ApplicationExitInfo.REASON_OTHER,
                -> R.string.exit_system
                else -> R.string.exit_unknown
            }
            return LastExit(info.timestamp, reason, "${info.reason} ${info.description.orEmpty()}".trim())
        }
    }
}
