package com.lyricbridge.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lyricbridge.app.LyricsSource
import com.lyricbridge.app.LyricsStatus
import com.lyricbridge.app.R
import java.util.Locale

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
    val clamp = { v: Int -> v.coerceIn(-10_000, 10_000) }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(contentPadding = StepPadding, onClick = { onChange(clamp(valueMs - 500)) }) { Text("−0.5") }
        FilledTonalButton(contentPadding = StepPadding, onClick = { onChange(clamp(valueMs - 100)) }) { Text("−0.1") }
        Text(
            stringResource(R.string.offset_value, formatOffset(valueMs)),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.widthIn(min = 64.dp),
        )
        FilledTonalButton(contentPadding = StepPadding, onClick = { onChange(clamp(valueMs + 100)) }) { Text("+0.1") }
        FilledTonalButton(contentPadding = StepPadding, onClick = { onChange(clamp(valueMs + 500)) }) { Text("+0.5") }
    }
}

@Composable
fun HSpace(w: Int = 8) = Spacer(Modifier.width(w.dp))
