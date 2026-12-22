package com.lyricbridge.app

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lyricbridge.app.ui.HomeScreen
import com.lyricbridge.app.ui.Screen
import com.lyricbridge.app.ui.ScreenHost
import com.lyricbridge.app.ui.SearchScreen
import com.lyricbridge.app.ui.SettingsScreen
import com.lyricbridge.app.ui.theme.LyricBridgeTheme

/** 画面は 3 枚だけなので、ナビゲーションライブラリは使わず状態で切り替える。 */
class MainActivity : ComponentActivity() {

    private var screen by mutableStateOf(Screen.Home)

    /** 通知から開くたびに増やし、検索画面をいまの曲で作り直す。 */
    private var searchRequest by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && tryRedirectToPlayer(intent, "onCreate")) {
            suppressTransition()
            finish()
            return
        }
        enableEdgeToEdge()
        // 言語を変えたあとに通知チャンネル名を付け直す
        MediaListener.createChannel(this)
        ServiceGuard.schedule(this)
        savedInstanceState?.getString(KEY_SCREEN)?.let { name ->
            Screen.entries.firstOrNull { it.name == name }?.let { screen = it }
        }
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            LyricBridgeTheme {
                ScreenHost(screen, onHome = { screen = Screen.Home }) { current, back ->
                    when (current) {
                        Screen.Home -> HomeScreen(onNavigate = { screen = it })
                        Screen.Search -> key(searchRequest) { SearchScreen(onBack = back) }
                        Screen.Settings -> SettingsScreen(onBack = back)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (tryRedirectToPlayer(intent, "onNewIntent")) {
            suppressTransition()
            finish()
            return
        }
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SCREEN, screen.name)
    }

    /** 通知の「歌詞を検索」から開かれたとき。 */
    private fun handleIntent(intent: Intent?) {
        if (intent?.getStringExtra(MediaListener.EXTRA_SCREEN) == MediaListener.SCREEN_SEARCH) {
            searchRequest++
            screen = Screen.Search
        }
    }

    private fun tryRedirectToPlayer(launchIntent: Intent?, source: String): Boolean {
        if (!Prefs.notifTapOpensPlayer(this)) return false
        val homePkg = resolveHomeLauncherPackage()
        val signal = MediaTapRedirect.fromLaunch(launchIntent, referrer, homePkg)
        val hasTarget = PlayerOpener.hasTarget()
        val matched = MediaTapRedirect.shouldRedirect(signal)
        val opened = if (hasTarget && matched) {
            PlayerOpener.openPlayer(this)
        } else {
            false
        }
        Log.i(
            TAG,
            MediaTapRedirect.describe(
                signal,
                opened,
                "$source hasTarget=$hasTarget match=$matched",
            ),
        )
        return opened
    }

    private fun resolveHomeLauncherPackage(): String? {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                packageManager.resolveActivity(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            info?.activityInfo?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    private fun suppressTransition() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private companion object {
        const val TAG = "LyricBridge"
        const val KEY_SCREEN = "screen"
    }
}
