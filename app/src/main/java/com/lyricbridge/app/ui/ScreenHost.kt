package com.lyricbridge.app.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * ホームの上に 1 枚だけ画面を重ねる。
 *
 * 「戻る」のスワイプ中は、指の動きに合わせて上の画面を縮めて下のホームを見せる（予測型「戻る」）。
 * 指を離せば戻り、引き返せば元に戻る。ホームからの「戻る」は OS のアニメーションに任せる。
 *
 * @param content 画面の中身。渡される関数はツールバーの「戻る」用
 */
@Composable
fun ScreenHost(screen: Screen, onHome: () -> Unit, content: @Composable (Screen, () -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    val homeState = rememberSaveableStateHolder()
    // 上の画面が出ている度合い（0 = ホームだけ、1 = 全面）
    val shown = remember { Animatable(if (screen == Screen.Home) 0f else 1f) }
    // 「戻る」のスワイプの進み具合
    val swipe = remember { Animatable(0f) }
    var fromRight by remember { mutableStateOf(false) }

    suspend fun leave() {
        shown.animateTo(0f, tween(180))
        onHome()
        swipe.snapTo(0f)
    }

    LaunchedEffect(screen) {
        if (screen != Screen.Home) shown.animateTo(1f, tween(220))
    }

    PredictiveBackHandler(enabled = screen != Screen.Home) { events ->
        try {
            events.collect {
                fromRight = it.swipeEdge == BackEventCompat.EDGE_RIGHT
                swipe.snapTo(it.progress)
            }
            // ここで待つと、次の「戻る」が来たときに途中で打ち切られてしまう
            scope.launch { leave() }
        } catch (e: CancellationException) {
            scope.launch { swipe.animateTo(0f) }
            throw e
        }
    }

    val homeVisible by remember(screen) {
        derivedStateOf { screen == Screen.Home || shown.value < 1f || swipe.value > 0f }
    }
    Box(Modifier.fillMaxSize()) {
        if (homeVisible) {
            homeState.SaveableStateProvider(Screen.Home.name) { content(Screen.Home) {} }
        }
        if (screen != Screen.Home) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.3f * shown.value }
                    .background(Color.Black),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = swipe.value
                        val side = if (fromRight && p > 0f) -1f else 1f
                        scaleX = 1f - 0.1f * p
                        scaleY = scaleX
                        translationX = side * size.width * (0.05f * p + 0.15f * (1f - shown.value))
                        alpha = shown.value
                        clip = p > 0f
                        shape = RoundedCornerShape(32.dp * p)
                    },
            ) {
                key(screen) { content(screen) { scope.launch { leave() } } }
            }
        }
    }
}
