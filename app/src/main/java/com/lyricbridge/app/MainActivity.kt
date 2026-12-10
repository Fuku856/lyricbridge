package com.lyricbridge.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lyricbridge.app.ui.AboutScreen
import com.lyricbridge.app.ui.HomeScreen
import com.lyricbridge.app.ui.Screen
import com.lyricbridge.app.ui.SearchScreen
import com.lyricbridge.app.ui.SettingsScreen
import com.lyricbridge.app.ui.theme.LyricBridgeTheme

/** 画面は 4 枚だけなので、ナビゲーションライブラリは使わず状態で切り替える。 */
class MainActivity : ComponentActivity() {

    private var screen by mutableStateOf(Screen.Home)

    /** 通知から開くたびに増やし、検索画面をいまの曲で作り直す。 */
    private var searchRequest by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 言語を変えたあとに通知チャンネル名を付け直す
        MediaListener.createChannel(this)
        savedInstanceState?.getString(KEY_SCREEN)?.let { name ->
            Screen.entries.firstOrNull { it.name == name }?.let { screen = it }
        }
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            LyricBridgeTheme {
                BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }
                val go: (Screen) -> Unit = { screen = it }
                val back = { screen = Screen.Home }
                when (screen) {
                    Screen.Home -> HomeScreen(onNavigate = go)
                    Screen.Search -> key(searchRequest) { SearchScreen(onBack = back) }
                    Screen.Settings -> SettingsScreen(onBack = back)
                    Screen.About -> AboutScreen(onBack = back)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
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

    private companion object {
        const val KEY_SCREEN = "screen"
    }
}
