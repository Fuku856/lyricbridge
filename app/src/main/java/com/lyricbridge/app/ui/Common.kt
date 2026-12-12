package com.lyricbridge.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.lyricbridge.app.Lrc
import com.lyricbridge.app.LyricsSource
import com.lyricbridge.app.LyricsStatus
import com.lyricbridge.app.PetitLyricsProvider
import com.lyricbridge.app.PlaybackClock
import com.lyricbridge.app.R
import com.lyricbridge.app.ServiceState
import com.lyricbridge.app.UnisonProvider
import com.lyricbridge.app.ui.theme.card
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 画面の種類。 */
enum class Screen { Home, Search, Settings }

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
    LyricsSource.PETIT -> stringResource(R.string.source_petit)
    LyricsSource.KUGOU -> stringResource(R.string.source_kugou)
    LyricsSource.LYRICSPLUS -> stringResource(R.string.source_lyricsplus)
    LyricsSource.UNISON -> stringResource(R.string.source_unison)
    LyricsSource.MANUAL -> stringResource(R.string.source_manual)
    LyricsSource.CACHE -> stringResource(R.string.source_cache)
    else -> source
}

/** 設定画面で名前の下に出す説明。 */
@Composable
fun sourceDesc(source: String): String = when (source) {
    LyricsSource.LOCAL -> stringResource(R.string.source_local_desc)
    LyricsSource.PETIT -> {
        val err = PetitLyricsProvider.lastError()
        when {
            !PetitLyricsProvider.configured() -> stringResource(R.string.source_petit_missing)
            err != null && PetitLyricsProvider.isIdError(err) -> stringResource(R.string.source_petit_rejected, err)
            err != null -> stringResource(R.string.source_petit_error, err)
            else -> stringResource(R.string.source_petit_desc)
        }
    }
    LyricsSource.KUGOU -> stringResource(R.string.source_kugou_desc)
    LyricsSource.LYRICSPLUS -> stringResource(R.string.source_lyricsplus_desc)
    LyricsSource.UNISON -> stringResource(R.string.source_unison_desc)
    else -> stringResource(R.string.source_lrclib_desc)
}

/**
 * Unison の歌詞のクレジット（Unison Community License が求める表記）。
 * 「Lyrics from Unison」は曲ページへ、投稿者名は投稿者ページへのリンク。Unison の歌詞でなければ何も出さない。
 */
@Composable
fun UnisonCredit(raw: String?) {
    val links = raw?.let { UnisonProvider.creditLinks(it) } ?: return
    val ctx = LocalContext.current
    val name = Lrc.tag(raw, "by")
    FlowRow(verticalArrangement = Arrangement.Center) {
        TextButton(onClick = { ctx.openUrl(links[0]) }) { Text(stringResource(R.string.unison_credit)) }
        if (!name.isNullOrEmpty()) {
            val curator = links[1]
            TextButton(onClick = { curator?.let { ctx.openUrl(it) } }, enabled = curator != null) {
                Text(stringResource(R.string.unison_credit_by, name))
            }
        }
    }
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

private val CardShape = RoundedCornerShape(20.dp)

/** 行の余白。[Group] の中の行はこれを付ける。 */
val RowPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)

/** どの画面にも共通の、ツールバーと縦に並ぶ中身。[onBack] があれば「戻る」を出す。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.canScrollBackward } }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                            }
                        }
                    },
                    actions = actions,
                )
                HorizontalDivider(color = if (scrolled) MaterialTheme.colorScheme.outlineVariant else Color.Transparent)
            }
        },
    ) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** 角丸の面にまとめた行。見出しは上、補足は下に、面の外へ出す。 */
@Composable
fun Group(
    title: String? = null,
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)
                    .semantics { heading() },
            )
        }
        Surface(Modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.card) {
            Column(content = content)
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
            )
        }
    }
}

/** [Group] の行のあいだの線。 */
@Composable
fun GroupDivider() = HorizontalDivider(
    Modifier.padding(horizontal = 16.dp),
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
)

/** 行の題名と、その下の小さな説明。 */
@Composable
fun RowText(title: String, desc: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (!desc.isNullOrEmpty()) {
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 淡い丸の上に置いたアイコン。 */
@Composable
fun IconBubble(icon: ImageVector, color: Color = MaterialTheme.colorScheme.primary) {
    Box(
        Modifier.size(44.dp).background(color.copy(alpha = 0.14f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color)
    }
}

/** 小さなラベル（取得元や「同期あり」など）。 */
@Composable
fun Badge(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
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
            .padding(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        HSpace(16)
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
