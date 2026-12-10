package com.lyricbridge.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.lyricbridge.app.Lrc
import com.lyricbridge.app.LyricsSource
import com.lyricbridge.app.LyricsStatus
import com.lyricbridge.app.PlaybackClock
import com.lyricbridge.app.R
import com.lyricbridge.app.ServiceState
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 画面の種類。 */
enum class Screen { Home, Search, Settings, About }

/** 外部の画面を開く。開けなければ短く知らせる。 */
fun Context.startSafely(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

fun Context.openUrl(url: String) {
    if (!startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
        Toast.makeText(this, url, Toast.LENGTH_LONG).show()
    }
}

fun Context.appLabel(pkg: String): String = try {
    val pm = packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (e: PackageManager.NameNotFoundException) {
    pkg
}

fun Context.appIcon(pkg: String): Drawable? = try {
    packageManager.getApplicationIcon(pkg)
} catch (e: PackageManager.NameNotFoundException) {
    null
}

/** アプリ名。パッケージ情報の読み込みは重いので裏で行い、読めるまでは空。 */
@Composable
fun rememberAppLabel(pkg: String): String {
    val ctx = LocalContext.current
    val label by produceState("", pkg) {
        value = withContext(Dispatchers.IO) { ctx.appLabel(pkg) }
    }
    return label
}

/** 3:05 のような表記。 */
fun formatDuration(sec: Long): String = String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)

/** +0.3 / −1.0 のような表記（単位は呼び出し側の文字列リソースで付ける）。 */
fun formatOffset(ms: Int): String {
    val v = String.format(Locale.ROOT, "%.1f", kotlin.math.abs(ms) / 1000f)
    return when {
        ms > 0 -> "+$v"
        ms < 0 -> "−$v"
        else -> v
    }
}

@Composable
fun sourceLabel(source: String): String = when (source) {
    LyricsSource.PLAYER -> stringResource(R.string.source_player)
    LyricsSource.LRCLIB -> stringResource(R.string.source_lrclib)
    LyricsSource.LOCAL -> stringResource(R.string.source_local)
    LyricsSource.MANUAL -> stringResource(R.string.source_manual)
    LyricsSource.CACHE -> stringResource(R.string.source_cache)
    else -> source
}

@Composable
fun statusLabel(status: LyricsStatus): String = when (status) {
    LyricsStatus.IDLE -> stringResource(R.string.lyrics_idle)
    LyricsStatus.SEARCHING -> stringResource(R.string.lyrics_searching)
    LyricsStatus.FOUND -> stringResource(R.string.lyrics_found)
    LyricsStatus.NOT_FOUND -> stringResource(R.string.lyrics_not_found)
    LyricsStatus.ERROR -> stringResource(R.string.lyrics_error)
    LyricsStatus.DISABLED -> stringResource(R.string.lyrics_disabled)
}

/** 見出し付きのカード。 */
@Composable
fun SectionCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

/** 小さなラベル（取得元や「同期あり」など）。 */
@Composable
fun Badge(text: String, container: Color = MaterialTheme.colorScheme.secondaryContainer) {
    Surface(color = container, shape = MaterialTheme.shapes.small) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private val StepPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)

/** −0.5 −0.1 [値] +0.1 +0.5 のステッパー。 */
@Composable
fun OffsetStepper(valueMs: Int, onChange: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(valueMs, -500, onChange)
        StepButton(valueMs, -100, onChange)
        Text(
            stringResource(R.string.offset_value, formatOffset(valueMs)),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 64.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        StepButton(valueMs, 100, onChange)
        StepButton(valueMs, 500, onChange)
    }
}

@Composable
private fun StepButton(valueMs: Int, step: Int, onChange: (Int) -> Unit) {
    // 「−0.5」だけでは何が起きるか分からないので、「歌詞を 0.5 秒早く」と読み上げる
    val amount = String.format(Locale.ROOT, "%.1f", kotlin.math.abs(step) / 1000f)
    val spoken = stringResource(if (step < 0) R.string.cd_earlier else R.string.cd_later, amount)
    FilledTonalButton(
        contentPadding = StepPadding,
        onClick = { onChange((valueMs + step).coerceIn(-10_000, 10_000)) },
    ) {
        Text(formatOffset(step), Modifier.clearAndSetSemantics { contentDescription = spoken })
    }
}

/** 行のどこを押しても切り替わるスイッチ。読み上げでは [content] の文字がスイッチの名前になる。 */
@Composable
fun SwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        HSpace()
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * いまの行の番号（まだなら -1）。画面が見えている間だけ、次の行の時刻に合わせて動く。
 *
 * @param offsetMs 掛けたいタイミング補正の合計。サービスへの反映を待たずに表示へ反映する
 */
@Composable
fun rememberLineIndex(state: ServiceState, offsetMs: Int): Int {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var index by remember { mutableIntStateOf(-1) }
    val extra = offsetMs - state.appliedOffsetMs
    LaunchedEffect(state.lines, state.playback, extra) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                val pos = state.playback.positionAt(SystemClock.elapsedRealtime()) - extra
                index = Lrc.indexAt(state.lines, pos)
                delay(PlaybackClock.untilNextLine(state.lines, index, pos, state.playback.speed, 60_000))
            } while (state.playback.speed > 0)
        }
    }
    return index
}

@Composable
fun HSpace(w: Int = 8) = Spacer(Modifier.width(w.dp))
