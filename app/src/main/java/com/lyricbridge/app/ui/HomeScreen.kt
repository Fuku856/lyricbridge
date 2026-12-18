package com.lyricbridge.app.ui

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyricbridge.app.LyricBridgeState
import com.lyricbridge.app.LyricsSource
import com.lyricbridge.app.LyricsStatus
import com.lyricbridge.app.LyricsStore
import com.lyricbridge.app.Prefs
import com.lyricbridge.app.R
import com.lyricbridge.app.ServiceGuard
import com.lyricbridge.app.ServiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 端末の設定から読む、セットアップの状態。 */
private data class Setup(
    val listenerAccess: Boolean,
    val notifPermission: Boolean,
    val batteryOk: Boolean,
    val autostartDone: Boolean,
)

private fun readSetup(ctx: Context): Setup {
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    return Setup(
        listenerAccess = ServiceGuard.hasAccess(ctx),
        notifPermission = Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        batteryOk = pm.isIgnoringBatteryOptimizations(ctx.packageName),
        autostartDone = Prefs.autostartConfirmed(ctx),
    )
}

/** ロック画面の歌詞は ColorOS（OPPO / OnePlus / realme）だけの機能。 */
private val isColorOs: Boolean
    get() = Build.MANUFACTURER.lowercase() in setOf("oppo", "oneplus", "realme")

private enum class RebindPhase { Idle, Waiting, Failed }

@Composable
fun HomeScreen(onNavigate: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val state by LyricBridgeState.state.collectAsStateWithLifecycle()
    var setup by remember { mutableStateOf(readSetup(ctx)) }
    // コントロールパネルのタイルでも切り替わるので、戻ってくるたびに読み直す
    var enabled by remember { mutableStateOf(Prefs.serviceEnabled(ctx)) }
    var showOffset by remember { mutableStateOf(false) }
    // シートを閉じたときにも読み直す
    val offsetMs = remember(state.trackId, state.playerPackage, showOffset) {
        Prefs.offsetFor(ctx, state.playerPackage, state.trackId)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        setup = readSetup(ctx)
        enabled = Prefs.serviceEnabled(ctx)
        // ColorOS は再インストールや再起動のあと自分でつなぎ直さないので、開くたびに確かめる
        ServiceGuard.checkSoon(ctx)
    }

    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(onClick = { onNavigate(Screen.Settings) }) {
                Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings_title))
            }
        },
    ) {
        if (!isColorOs) {
            item { NotColorOsCard() }
        }
        val nowPlaying: @Composable () -> Unit = {
            NowPlayingCard(
                state = state,
                offsetMs = offsetMs,
                onSearch = { onNavigate(Screen.Search) },
                onTiming = { showOffset = true },
            )
        }
        val reload = { setup = readSetup(ctx) }
        // セットアップが済んだら、毎日見る「再生中」を上に出す
        if (!enabled) {
            item {
                PausedCard(onEnable = {
                    ServiceGuard.setEnabled(ctx, true)
                    enabled = true
                })
            }
        } else if (setupSteps(setup, state.connected).all { it }) {
            item { nowPlaying() }
            item { ReadyCard(setup, state, onChanged = reload) }
        } else {
            item { StatusHeader(setup, state) }
            item { Group(stringResource(R.string.setup_title)) { SetupItems(setup, state, reload) } }
            item { nowPlaying() }
        }
        item {
            Group(stringResource(R.string.how_title)) {
                Text(
                    stringResource(R.string.how_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(RowPadding),
                )
            }
        }
    }

    if (showOffset && state.trackId.isNotEmpty()) {
        OffsetSheet(state, onDismiss = { showOffset = false })
    }
}

/** セットアップの各項目が済んでいるか。接続は、アクセスを許可するまで項目に出さない。 */
private fun setupSteps(s: Setup, connected: Boolean): List<Boolean> =
    listOfNotNull(s.listenerAccess, s.notifPermission, connected.takeIf { s.listenerAccess }, s.batteryOk, s.autostartDone)

@Composable
private fun NotColorOsCard() {
    Group {
        Row(Modifier.padding(RowPadding), verticalAlignment = Alignment.CenterVertically) {
            IconBubble(Icons.Outlined.WarningAmber, MaterialTheme.colorScheme.error)
            HSpace(16)
            Text(stringResource(R.string.not_coloros), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StatusHeader(setup: Setup, state: ServiceState) {
    val steps = setupSteps(setup, state.connected)
    Group {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Outlined.Checklist)
                HSpace(16)
                StatusText(
                    stringResource(R.string.status_pending, steps.count { !it }),
                    stringResource(R.string.status_pending_hint),
                )
            }
            LinearProgressIndicator(
                progress = { steps.count { it } / steps.size.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Lyric Bridge をオフにしている間、ほかのカードの代わりに出す。 */
@Composable
private fun PausedCard(onEnable: () -> Unit) {
    Group {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Outlined.PauseCircle, MaterialTheme.colorScheme.outline)
                HSpace(16)
                StatusText(stringResource(R.string.status_paused), stringResource(R.string.status_paused_hint))
            }
            Button(onClick = onEnable, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_turn_on))
            }
        }
    }
}

@Composable
private fun StatusText(title: String, hint: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 準備ができたあとの 1 行。押すとセットアップの項目を開ける。 */
@Composable
private fun ReadyCard(setup: Setup, state: ServiceState, onChanged: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Group {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = stringResource(R.string.setup_title)) { open = !open }
                .padding(RowPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBubble(Icons.Filled.Check)
            HSpace(16)
            StatusText(
                stringResource(R.string.status_ready),
                stringResource(R.string.status_ready_hint),
                Modifier.weight(1f),
            )
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(open) {
            Column {
                GroupDivider()
                SetupItems(setup, state, onChanged)
            }
        }
    }
}

@Composable
private fun SetupItems(setup: Setup, state: ServiceState, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    var rebind by remember { mutableStateOf(RebindPhase.Idle) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onChanged()
        // 2 回断ると OS はダイアログを出さなくなる。その場合はアプリの通知設定を開く
        if (!granted && Build.VERSION.SDK_INT >= 33 &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false
        ) {
            ctx.startSafely(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
            )
        }
    }

    // 再接続：最大 3 秒待って、つながらなければ手順を表示する
    LaunchedEffect(rebind) {
        if (rebind != RebindPhase.Waiting) return@LaunchedEffect
        ServiceGuard.reconnect(ctx)
        val ok = withTimeoutOrNull(3000) {
            snapshotFlow { LyricBridgeState.state.value.connected }.first { it }
        }
        rebind = if (ok == true) RebindPhase.Idle else RebindPhase.Failed
    }

    val openListenerSettings = {
        ctx.startSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) ||
            ctx.startSafely(Intent(Settings.ACTION_SETTINGS))
    }

    SetupItem(
        done = setup.listenerAccess,
        title = stringResource(R.string.setup_access_title),
        desc = stringResource(R.string.setup_access_desc),
    ) {
        FilledTonalButton(onClick = { openListenerSettings() }) { Text(stringResource(R.string.action_open_settings)) }
    }
    GroupDivider()
    SetupItem(
        done = setup.notifPermission,
        title = stringResource(R.string.setup_notif_title),
        desc = stringResource(R.string.setup_notif_desc),
    ) {
        FilledTonalButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }) { Text(stringResource(R.string.action_allow)) }
    }
    if (setup.listenerAccess) {
        GroupDivider()
        SetupItem(
            done = state.connected,
            title = stringResource(R.string.setup_service_title),
            desc = when (rebind) {
                RebindPhase.Failed -> stringResource(R.string.setup_service_failed)
                else -> stringResource(R.string.setup_service_desc)
            },
        ) {
            when (rebind) {
                RebindPhase.Waiting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    HSpace()
                    Text(stringResource(R.string.setup_service_waiting))
                }
                RebindPhase.Failed -> Row {
                    FilledTonalButton(onClick = { openListenerSettings() }) {
                        Text(stringResource(R.string.action_open_settings))
                    }
                    HSpace()
                    OutlinedButton(onClick = { rebind = RebindPhase.Waiting }) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
                RebindPhase.Idle -> FilledTonalButton(onClick = { rebind = RebindPhase.Waiting }) {
                    Text(stringResource(R.string.action_reconnect))
                }
            }
        }
    }
    GroupDivider()
    SetupItem(
        done = setup.batteryOk,
        title = stringResource(R.string.setup_battery_title),
        desc = stringResource(R.string.setup_battery_desc),
    ) {
        FilledTonalButton(onClick = {
            @Suppress("BatteryLife")
            val direct = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + ctx.packageName),
            )
            ctx.startSafely(direct) || ctx.startSafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }) { Text(stringResource(R.string.action_allow)) }
    }
    GroupDivider()
    SetupItem(
        done = setup.autostartDone,
        title = stringResource(R.string.setup_autostart_title),
        desc = stringResource(R.string.setup_autostart_desc),
        onUndo = { Prefs.setAutostartConfirmed(ctx, false); onChanged() },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { openAutostartSettings(ctx) }) {
                Text(stringResource(R.string.action_open_settings))
            }
            OutlinedButton(onClick = { Prefs.setAutostartConfirmed(ctx, true); onChanged() }) {
                Text(stringResource(R.string.action_mark_done))
            }
        }
    }
}

/** ColorOS の自動起動の画面。版によって場所が違うので順に試し、だめならアプリ情報を開く。 */
private fun openAutostartSettings(ctx: Context) {
    val candidates = listOf(
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
    )
    for (c in candidates) {
        if (ctx.startSafely(Intent().setComponent(c))) return
    }
    ctx.startSafely(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)),
    )
}

/** チェックリストの 1 行。済んだ項目はタイトルだけにたたむ。 */
@Composable
private fun SetupItem(
    done: Boolean,
    title: String,
    desc: String,
    onUndo: (() -> Unit)? = null,
    action: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(RowPadding),
        verticalAlignment = if (done) Alignment.CenterVertically else Alignment.Top,
    ) {
        val icon: ImageVector = if (done) Icons.Filled.CheckCircle else Icons.Outlined.Circle
        Icon(
            icon,
            contentDescription = if (done) stringResource(R.string.cd_done) else stringResource(R.string.cd_todo),
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
        HSpace(16)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                if (done && onUndo != null) {
                    TextButton(onClick = onUndo) { Text(stringResource(R.string.action_undo)) }
                }
            }
            if (!done) {
                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                action()
            }
        }
    }
}

@Composable
private fun NowPlayingCard(state: ServiceState, offsetMs: Int, onSearch: () -> Unit, onTiming: () -> Unit) {
    Group(stringResource(R.string.now_title)) {
        if (!state.hasTrack) {
            Row(Modifier.padding(RowPadding), verticalAlignment = Alignment.CenterVertically) {
                IconBubble(Icons.Outlined.MusicNote, MaterialTheme.colorScheme.onSurfaceVariant)
                HSpace(16)
                Text(
                    stringResource(R.string.now_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Group
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayerIcon(state.playerPackage)
                HSpace(14)
                Column {
                    Text(
                        state.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(state.artist, rememberAppLabel(state.playerPackage))
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (state.lines.isNotEmpty()) CurrentLines(state, offsetMs)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.lyricsStatus == LyricsStatus.SEARCHING) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                val failed = state.lyricsStatus == LyricsStatus.NOT_FOUND || state.lyricsStatus == LyricsStatus.ERROR
                Badge(
                    statusLabel(state.lyricsStatus),
                    if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
                if (state.source.isNotEmpty()) Badge(sourceLabel(state.source), MaterialTheme.colorScheme.onSurfaceVariant)
                if (offsetMs != 0) {
                    Badge(
                        stringResource(R.string.now_offset, stringResource(R.string.offset_value, formatOffset(offsetMs))),
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            UnisonCredit(rememberShownRaw(state))
            if (state.lyricsStatus == LyricsStatus.NOT_FOUND) {
                Text(stringResource(R.string.now_not_found_hint), style = MaterialTheme.typography.bodyMedium)
            }
            if (state.lyricsStatus == LyricsStatus.ERROR) {
                Text(stringResource(R.string.now_error_hint), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = { LyricBridgeState.hooks?.reloadLyrics() }) {
                    Text(stringResource(R.string.action_retry))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSearch, modifier = Modifier.weight(1f), contentPadding = ActionPadding) {
                    ActionLabel(Icons.Filled.Search, stringResource(R.string.action_search_lyrics))
                }
                FilledTonalButton(
                    onClick = onTiming,
                    enabled = state.lyricsStatus == LyricsStatus.FOUND,
                    modifier = Modifier.weight(1f),
                    contentPadding = ActionPadding,
                ) {
                    ActionLabel(Icons.Outlined.Timer, stringResource(R.string.action_timing))
                }
            }
        }
    }
}

private val ActionPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)

/**
 * 表示中の歌詞の LRC（保存済みのものだけ）。Unison の歌詞ならクレジットを出すために中身を見る。
 * 手動で選んだ歌詞も対象にするので、取得元ではなく中身で判断する。
 */
@Composable
private fun rememberShownRaw(state: ServiceState): String? {
    val ctx = LocalContext.current
    val raw by produceState<String?>(null, state.trackId, state.source, state.lyricsStatus) {
        value = if (state.lyricsStatus != LyricsStatus.FOUND || state.trackId.isEmpty() ||
            state.source == LyricsSource.PLAYER || state.source == LyricsSource.LOCAL
        ) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val store = LyricsStore(ctx)
                (store.readManual(state.trackId) ?: store.readCache(state.trackId))?.raw
            }
        }
    }
    return raw
}

@Composable
private fun ActionLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    HSpace()
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** 再生しているアプリのアイコン。読み込みは重いので裏で行い、読めるまでは音符を出す。 */
@Composable
private fun PlayerIcon(pkg: String) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) { ctx.appIcon(pkg)?.toBitmap(132, 132)?.asImageBitmap() }
    }
    when (val i = icon) {
        null -> IconBubble(Icons.Outlined.MusicNote)
        else -> Image(i, contentDescription = null, modifier = Modifier.size(44.dp))
    }
}

/** いまの行を大きく、次の行を薄く出す。 */
@Composable
private fun CurrentLines(state: ServiceState, offsetMs: Int) {
    val i = rememberLineIndex(state, offsetMs)
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), RoundedCornerShape(14.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            lineAt(state, i).ifEmpty { "♪" },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            // 行の長さでカードの高さが変わると、下のボタンが動いて押しにくい
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            lineAt(state, i + 1),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun lineAt(state: ServiceState, index: Int): String = state.lines.getOrNull(index)?.text.orEmpty()

/** 前・いま・次の行。聞きながらタイミングを合わせるための見本。 */
@Composable
private fun LinePreview(state: ServiceState, offsetMs: Int) {
    val i = rememberLineIndex(state, offsetMs)
    val faded = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        PreviewLine(lineAt(state, i - 1), MaterialTheme.typography.bodyMedium, faded)
        PreviewLine(lineAt(state, i).ifEmpty { "♪" }, MaterialTheme.typography.titleLarge, MaterialTheme.colorScheme.primary)
        PreviewLine(lineAt(state, i + 1), MaterialTheme.typography.bodyMedium, faded)
    }
}

@Composable
private fun PreviewLine(text: String, style: TextStyle, color: Color) {
    Text(
        text,
        style = style,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

/**
 * 曲ごとと、今のプレイヤーごとのタイミング補正。変えるとすぐロック画面に反映する
 * （連打はサービス側でまとめる）。
 */
@Composable
private fun OffsetSheet(state: ServiceState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val trackId = state.trackId
    val pkg = state.playerPackage
    var value by remember(trackId) { mutableIntStateOf(Prefs.trackOffsetMs(ctx, trackId)) }
    var player by remember(pkg) { mutableIntStateOf(Prefs.playerOffsetMs(ctx, pkg)) }
    val global = Prefs.globalOffsetMs(ctx)
    val set: (Int) -> Unit = { v ->
        value = v
        Prefs.setTrackOffsetMs(ctx, trackId, v)
        LyricBridgeState.hooks?.reapplyOffset()
    }
    val setPlayer: (Int) -> Unit = { v ->
        player = v
        Prefs.setPlayerOffsetMs(ctx, pkg, v)
        LyricBridgeState.hooks?.reapplyOffset()
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.timing_title), style = MaterialTheme.typography.titleLarge)
            Text(state.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinePreview(state, Prefs.totalOffsetMs(global, player, value))
            Text(stringResource(R.string.timing_desc), style = MaterialTheme.typography.bodyMedium)
            OffsetStepper(value, set)
            TextButton(onClick = { set(0) }, enabled = value != 0) { Text(stringResource(R.string.action_reset)) }
            if (pkg.isNotEmpty()) {
                // 名前が読めるまではパッケージ名で出す
                val app = rememberAppLabel(pkg).ifEmpty { pkg }
                HorizontalDivider()
                Text(stringResource(R.string.timing_player_title, app), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.timing_player_desc, app), style = MaterialTheme.typography.bodyMedium)
                OffsetStepper(player, setPlayer)
                TextButton(onClick = { setPlayer(0) }, enabled = player != 0) {
                    Text(stringResource(R.string.action_reset))
                }
            }
            if (global != 0) {
                Text(
                    stringResource(R.string.timing_global_note, stringResource(R.string.offset_value, formatOffset(global))),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
