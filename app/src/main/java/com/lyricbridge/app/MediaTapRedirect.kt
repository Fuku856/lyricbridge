package com.lyricbridge.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log

/**
 * MainActivity が受け取った起動情報が、ColorOS のライブ通知（Seedling / 流体雲）や
 * SystemUI のメディアカードからのランチャー起動かどうかを判定する。
 *
 * ホーム画面アイコン、最近使ったアプリからの復帰、歌詞の通知本体、「歌詞を検索」ボタンからの
 * 起動は転送しない。
 */
object MediaTapRedirect {
    private const val TAG = "LyricBridge"
    const val EXTRA_OPLUS_SEEDLING = "isFromOplusSeedling"
    const val EXTRA_MEDIA_ID = "mediaId"
    const val ACTION_MUSIC_PLAYER = "android.intent.action.MUSIC_PLAYER"

    data class LaunchSignal @JvmOverloads constructor(
        val action: String?,
        val hasLauncherCategory: Boolean,
        val hasMusicAppCategory: Boolean,
        val launchedFromHistory: Boolean,
        val hasSourceBounds: Boolean,
        val hasScreenExtra: Boolean,
        val isFromLyricsNotification: Boolean,
        val isFromOplusSeedling: Boolean,
        val hasMediaSeedlingExtra: Boolean,
        val referrerPackage: String?,
        val homeLauncherPackage: String?,
        val extraKeys: List<String> = emptyList(),
    )

    @JvmStatic
    fun shouldRedirect(signal: LaunchSignal): Boolean {
        // 履歴復帰・画面指定（歌詞検索など）・歌詞通知本体のタップは絶対に転送しない
        if (signal.launchedFromHistory || signal.hasScreenExtra || signal.isFromLyricsNotification) {
            return false
        }
        // ColorOS Seedling（流体雲）経由の起動。mediaId 等が無い非メディア Seedling（おすすめアプリ等）は
        // Rule 3（referrer 判定）へ流さず明示的に除外する
        if (signal.isFromOplusSeedling) {
            return signal.hasMediaSeedlingExtra
        }
        // Android 標準の音楽プレイヤー起動
        if (signal.action == ACTION_MUSIC_PLAYER || signal.hasMusicAppCategory) {
            return true
        }
        // SystemUI / ColorOS ライブ通知系からのランチャーフォールバック（ホームアイコンは sourceBounds あり）
        if (signal.action == Intent.ACTION_MAIN
            && signal.hasLauncherCategory
            && !signal.hasSourceBounds
            && isSystemUiMediaReferrer(signal.referrerPackage, signal.homeLauncherPackage)
        ) {
            return true
        }
        return false
    }

    @JvmStatic
    fun isSystemUiMediaReferrer(referrerPackage: String?, homeLauncherPackage: String?): Boolean {
        val ref = referrerPackage?.trim().orEmpty()
        if (ref.isEmpty()) return false
        if (!homeLauncherPackage.isNullOrBlank() && ref == homeLauncherPackage.trim()) return false
        return ref == "com.android.systemui"
            || ref == "com.coloros.systemui"
            || matchesPackagePrefix(ref, "com.oplus.systemui")
            || matchesPackagePrefix(ref, "com.oplus.pantanal")
            || matchesPackagePrefix(ref, "com.oplus.seedling")
            || matchesPackagePrefix(ref, "com.oplus.livealert")
    }

    private fun matchesPackagePrefix(ref: String, base: String): Boolean =
        ref == base || ref.startsWith("$base.")

    @JvmStatic
    fun isTruthyFlag(value: Any?): Boolean =
        value == true || (value is String && value.equals("true", ignoreCase = true))

    @JvmStatic
    fun hasMediaSeedlingKey(keys: Collection<String>): Boolean = keys.any { key ->
        if (key.equals(EXTRA_MEDIA_ID, ignoreCase = true)) {
            true
        } else if (key.equals(EXTRA_OPLUS_SEEDLING, ignoreCase = true)) {
            false
        } else {
            val lower = key.lowercase()
            lower.contains("media") || lower.contains("playerid")
        }
    }

    @JvmStatic
    fun extractReferrerPackage(referrerUri: Uri?, referrerName: String?): String? {
        if (referrerUri != null) {
            val scheme = referrerUri.scheme
            val host = referrerUri.host
            if ("android-app".equals(scheme, ignoreCase = true) && !host.isNullOrBlank()) {
                return host.trim()
            }
            val uriPkg = extractReferrerPackageFromString(referrerUri.toString())
            if (uriPkg != null) return uriPkg
        }
        return extractReferrerPackageFromString(referrerName)
    }

    @JvmStatic
    fun extractReferrerPackageFromString(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val prefix = "android-app://"
        if (s.startsWith(prefix, ignoreCase = true)) {
            val rest = s.substring(prefix.length)
            val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            val host = (if (end >= 0) rest.substring(0, end) else rest).trim()
            return host.ifEmpty { null }
        }
        if (s.contains(':') || s.contains('/')) return null
        return s
    }

    fun fromLaunch(
        intent: Intent?,
        activityReferrer: Uri?,
        homeLauncherPackage: String?,
    ): LaunchSignal {
        if (intent == null) {
            return LaunchSignal(
                action = null,
                hasLauncherCategory = false,
                hasMusicAppCategory = false,
                launchedFromHistory = false,
                hasSourceBounds = false,
                hasScreenExtra = false,
                isFromLyricsNotification = false,
                isFromOplusSeedling = false,
                hasMediaSeedlingExtra = false,
                referrerPackage = extractReferrerPackage(activityReferrer, null),
                homeLauncherPackage = homeLauncherPackage,
                extraKeys = emptyList(),
            )
        }

        val action = intent.action
        val hasLauncherCategory = intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        val hasMusicAppCategory = intent.hasCategory(Intent.CATEGORY_APP_MUSIC)
        val launchedFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        val hasSourceBounds = intent.sourceBounds != null

        var extraKeys: List<String> = emptyList()
        var hasScreenExtra = false
        var isFromLyricsNotification = false
        var isFromOplusSeedling = false
        var hasMediaSeedlingExtra = false
        var intentReferrerUri: Uri? = null
        var intentReferrerName: String? = null

        try {
            val bundle = intent.extras
            if (bundle != null) {
                extraKeys = bundle.keySet().sorted()
                hasScreenExtra = !bundle.getString(MediaListener.EXTRA_SCREEN).isNullOrEmpty()
                isFromLyricsNotification = bundle.getBoolean(MediaListener.EXTRA_FROM_NOTIFICATION, false)
                @Suppress("DEPRECATION")
                isFromOplusSeedling = isTruthyFlag(bundle.get(EXTRA_OPLUS_SEEDLING))
                hasMediaSeedlingExtra = hasMediaSeedlingKey(extraKeys)
            }
        } catch (t: Throwable) {
            // 外部・OEM の独自 Parcelable で展開に失敗してもアプリを落とさない
            Log.w(TAG, "launch extras", t)
        }

        try {
            intentReferrerUri = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_REFERRER)
            }
            intentReferrerName = intent.getStringExtra(Intent.EXTRA_REFERRER_NAME)
        } catch (t: Throwable) {
            Log.w(TAG, "launch referrer", t)
        }

        val referrerPackage = extractReferrerPackage(intentReferrerUri, intentReferrerName)
            ?: extractReferrerPackage(activityReferrer, null)

        return LaunchSignal(
            action = action,
            hasLauncherCategory = hasLauncherCategory,
            hasMusicAppCategory = hasMusicAppCategory,
            launchedFromHistory = launchedFromHistory,
            hasSourceBounds = hasSourceBounds,
            hasScreenExtra = hasScreenExtra,
            isFromLyricsNotification = isFromLyricsNotification,
            isFromOplusSeedling = isFromOplusSeedling,
            hasMediaSeedlingExtra = hasMediaSeedlingExtra,
            referrerPackage = referrerPackage,
            homeLauncherPackage = homeLauncherPackage,
            extraKeys = extraKeys,
        )
    }

    fun describe(signal: LaunchSignal, redirected: Boolean, detail: String): String =
        "launch $detail redirected=$redirected" +
            " action=${signal.action}" +
            " launcher=${signal.hasLauncherCategory}" +
            " music=${signal.hasMusicAppCategory}" +
            " history=${signal.launchedFromHistory}" +
            " bounds=${signal.hasSourceBounds}" +
            " fromNotif=${signal.isFromLyricsNotification}" +
            " screen=${signal.hasScreenExtra}" +
            " seedling=${signal.isFromOplusSeedling}" +
            " mediaExtra=${signal.hasMediaSeedlingExtra}" +
            " ref=${signal.referrerPackage}" +
            " home=${signal.homeLauncherPackage}" +
            " extras=${signal.extraKeys}"
}
