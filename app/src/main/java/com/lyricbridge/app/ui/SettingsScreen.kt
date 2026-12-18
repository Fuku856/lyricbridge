package com.lyricbridge.app.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon as GraphicsIcon
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyricbridge.app.LastExit
import com.lyricbridge.app.LocalLrcProvider
import com.lyricbridge.app.LyricBridgeState
import com.lyricbridge.app.LyricsSource
import com.lyricbridge.app.LyricsStore
import com.lyricbridge.app.LyricsTileService
import com.lyricbridge.app.Prefs
import com.lyricbridge.app.R
import com.lyricbridge.app.ServiceGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    // 保存した歌詞の一覧は設定の上に重ねる（ScreenHost が重ねられるのは 1 枚だけ）
    var library by rememberSaveable { mutableStateOf(false) }
    // 一覧を閉じるたびに増やし、件数を読み直す
    var libraryClosed by remember { mutableIntStateOf(0) }
    Box {
        // 一覧を開いている間は、下の設定を読み上げない（スクロール位置は残すので外さずに隠す）
        Box(if (library) Modifier.clearAndSetSemantics {} else Modifier) {
            AppScaffold(stringResource(R.string.settings_title), onBack) {
                item { GeneralSection() }
                item { SourcesSection() }
                item { TimingSection() }
                item { PlayerTimingSection() }
                item { AppsSection() }
                item { NotificationSection() }
                item { CacheSection(libraryClosed, onOpenLibrary = { library = true }) }
                item { AdvancedSection() }
                item { AboutSection() }
            }
        }
        if (library) {
            val close: () -> Unit = {
                library = false
                libraryClosed++
            }
            BackHandler(onBack = close)
            LibraryScreen(onBack = close)
        }
    }
}

// ---- 全般 ----

@Composable
private fun GeneralSection() {
    val ctx = LocalContext.current
    // コントロールパネルのタイルでも切り替わる
    val enabled by Prefs.serviceEnabledFlow(ctx).collectAsStateWithLifecycle()
    val tileAdded by Prefs.tileAddedFlow(ctx).collectAsStateWithLifecycle()
    Group(stringResource(R.string.general_title)) {
        SwitchRow(
            checked = enabled,
            onCheckedChange = { ServiceGuard.setEnabled(ctx, it) },
        ) {
            RowText(stringResource(R.string.enabled_title), stringResource(R.string.enabled_desc), Modifier.weight(1f))
        }
        // 追加済みでも行は隠さない。手で外したという知らせが来ない機種があり、隠すと二度と出てこなくなる
        if (Build.VERSION.SDK_INT >= 33) {
            GroupDivider()
            AddTileRow(tileAdded)
        }
    }
}

/**
 * コントロールパネルにタイルを足すよう、システムに頼む（Android 13 以降）。
 * [added] は覚えている状態にすぎないので、追加済みでもボタンは押せるままにする。
 * まだあればシステムは確認を出さずにそう答え、外されていれば追加の確認を出す。
 */
@androidx.annotation.RequiresApi(33)
@Composable
private fun AddTileRow(added: Boolean) {
    val ctx = LocalContext.current
    /** 頼んだ結果。まだなら null。 */
    var result by remember { mutableStateOf<Int?>(null) }
    val label = stringResource(R.string.tile_label)
    Row(Modifier.fillMaxWidth().padding(RowPadding), verticalAlignment = Alignment.CenterVertically) {
        val note = when (result) {
            // 足せた・すでにある・断られた・まだ前の確認が出ている・画面が前面にない：
            // どれももう一度押せばよいので、覚えている状態に合わせた説明を出す
            null,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_ERROR_REQUEST_IN_PROGRESS,
            StatusBarManager.TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND,
            -> stringResource(if (added) R.string.tile_add_added else R.string.tile_add_desc)
            // ColorOS などでこの仕組みが使えないとき（例外、ステータスバーがない、など）
            else -> stringResource(R.string.tile_add_manual)
        }
        RowText(stringResource(R.string.tile_add_title), note, Modifier.weight(1f))
        HSpace(16)
        FilledTonalButton(onClick = {
            try {
                ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(
                    ComponentName(ctx, LyricsTileService::class.java),
                    label,
                    GraphicsIcon.createWithResource(ctx, R.drawable.ic_tile_lyrics),
                    ctx.mainExecutor,
                ) {
                    result = it
                    when (it) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> Prefs.setTileAdded(ctx, true)
                        // まだある。確認は出ないので、押しても何も起きなかったと思われないようトーストで伝える
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                            Toast.makeText(ctx, R.string.tile_add_already, Toast.LENGTH_SHORT).show()
                            Prefs.setTileAdded(ctx, true)
                        }
                        // 確認が出て断られた。確認が出たのだから、タイルは今ない
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Prefs.setTileAdded(ctx, false)
                    }
                }
            } catch (e: Exception) {
                result = -1
            }
        }) { Text(stringResource(R.string.action_add)) }
    }
}

// ---- 歌詞ソース ----

@Composable
private fun SourcesSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var order by remember { mutableStateOf(Prefs.sourceOrder(ctx)) }
    var enabled by remember { mutableStateOf(order.associateWith { Prefs.sourceEnabled(ctx, it) }) }
    var tree by remember { mutableStateOf(Prefs.localTreeUri(ctx)) }
    var indexCount by remember { mutableStateOf<Int?>(null) }
    var scanning by remember { mutableStateOf(false) }

    fun rescan() {
        scanning = true
        scope.launch {
            indexCount = withContext(Dispatchers.IO) { LocalLrcProvider.rescan(ctx) }
            scanning = false
            LyricBridgeState.hooks?.reloadLyrics()
        }
    }

    LaunchedEffect(tree) {
        if (tree != null) indexCount = withContext(Dispatchers.IO) { LocalLrcProvider.indexSize(ctx) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 読み取り権限を保存しないと、再起動後にファイルを読めなくなる
        ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        Prefs.setLocalTreeUri(ctx, uri.toString())
        tree = uri.toString()
        rescan()
    }

    fun move(id: String, delta: Int) {
        val i = order.indexOf(id)
        val j = i + delta
        if (j !in order.indices) return
        order = order.toMutableList().apply { add(j, removeAt(i)) }
        Prefs.setSourceOrder(ctx, order)
        LyricBridgeState.hooks?.reloadLyrics()
    }

    Group(stringResource(R.string.sources_title), note = stringResource(R.string.sources_desc)) {
        order.forEachIndexed { index, id ->
            if (index > 0) GroupDivider()
            val label = sourceLabel(id)
            SwitchRow(
                checked = enabled[id] == true,
                onCheckedChange = {
                    Prefs.setSourceEnabled(ctx, id, it)
                    enabled = enabled + (id to it)
                    LyricBridgeState.hooks?.reloadLyrics()
                },
            ) {
                RowText(
                    label,
                    sourceDesc(id),
                    Modifier.weight(1f),
                )
                // 動かせる向きだけを出す
                if (index > 0) {
                    IconButton(onClick = { move(id, -1) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.cd_move_up, label))
                    }
                }
                if (index < order.size - 1) {
                    IconButton(onClick = { move(id, 1) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.cd_move_down, label))
                    }
                }
            }
            if (id == LyricsSource.LOCAL) {
                val folder = tree?.let { folderName(it) }
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        when {
                            folder == null -> stringResource(R.string.local_no_folder)
                            scanning -> stringResource(R.string.local_scanning, folder)
                            else -> stringResource(R.string.local_folder, folder, indexCount ?: 0)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { picker.launch(null) }, enabled = !scanning) {
                            Text(stringResource(if (tree == null) R.string.action_choose_folder else R.string.action_change_folder))
                        }
                        if (tree != null) {
                            FilledTonalButton(onClick = { rescan() }, enabled = !scanning) {
                                if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Text(stringResource(R.string.action_rescan))
                            }
                            TextButton(onClick = {
                                tree?.let { t ->
                                    try {
                                        ctx.contentResolver.releasePersistableUriPermission(
                                            Uri.parse(t), Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                        )
                                    } catch (_: SecurityException) {
                                    }
                                }
                                Prefs.setLocalTreeUri(ctx, null)
                                tree = null
                                indexCount = null
                                // 読み込み中だと終わるまで待つので、メインスレッドでは呼ばない
                                scope.launch {
                                    withContext(Dispatchers.IO) { LocalLrcProvider.clear(ctx) }
                                    LyricBridgeState.hooks?.reloadLyrics()
                                }
                            }, enabled = !scanning) { Text(stringResource(R.string.action_remove)) }
                        }
                    }
                }
            }
        }
    }
}

/** "primary:Music/Lyrics" → "Music/Lyrics" */
private fun folderName(tree: String): String = try {
    DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfter(':').ifEmpty { "/" }
} catch (_: Exception) {
    tree
}

// ---- タイミング ----

@Composable
private fun TimingSection() {
    val ctx = LocalContext.current
    var value by remember { mutableIntStateOf(Prefs.globalOffsetMs(ctx)) }
    Group(stringResource(R.string.timing_global_title), note = stringResource(R.string.timing_global_desc)) {
        Box(Modifier.padding(16.dp)) {
            OffsetStepper(value) {
                value = it
                Prefs.setGlobalOffsetMs(ctx, it)
                LyricBridgeState.hooks?.reapplyOffset()
            }
        }
    }
}

/**
 * 補正を入れたプレイヤーの一覧。プレイヤーの補正は再生中の曲のシートでしか変えられないので、
 * ここで値を確かめ、0 に戻せるようにする。
 */
@Composable
private fun PlayerTimingSection() {
    val ctx = LocalContext.current
    var offsets by remember { mutableStateOf(Prefs.playerOffsets(ctx)) }
    // 名前の読み込みは重いので裏で行う
    val rows by produceState<List<Pair<String, String>>?>(null, offsets) {
        value = withContext(Dispatchers.IO) {
            offsets.keys.map { it to ctx.appLabel(it) }.sortedBy { it.second.lowercase() }
        }
    }
    Group(stringResource(R.string.timing_players_title), note = stringResource(R.string.timing_players_desc)) {
        if (offsets.isEmpty()) {
            Text(
                stringResource(R.string.timing_players_empty),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(RowPadding),
            )
        }
        rows?.filter { it.first in offsets }?.forEachIndexed { index, (pkg, label) ->
            if (index > 0) GroupDivider()
            Row(Modifier.fillMaxWidth().padding(RowPadding), verticalAlignment = Alignment.CenterVertically) {
                RowText(
                    label,
                    stringResource(R.string.offset_value, formatOffset(offsets[pkg] ?: 0)),
                    Modifier.weight(1f),
                )
                HSpace(16)
                val cd = stringResource(R.string.cd_reset_player_timing, label)
                TextButton(
                    onClick = {
                        Prefs.setPlayerOffsetMs(ctx, pkg, 0)
                        offsets = Prefs.playerOffsets(ctx)
                        LyricBridgeState.hooks?.reapplyOffset()
                    },
                    modifier = Modifier.semantics { contentDescription = cd },
                ) { Text(stringResource(R.string.action_reset)) }
            }
        }
    }
}

// ---- 対象アプリ ----

private class AppRow(val pkg: String, val label: String, val icon: ImageBitmap?)

@Composable
private fun AppsSection() {
    val ctx = LocalContext.current
    // 名前とアイコンの読み込みは重いので裏で行う。null は読み込み中
    val apps by produceState<List<AppRow>?>(null) {
        value = withContext(Dispatchers.IO) {
            Prefs.seenPackages(ctx)
                .map { AppRow(it, ctx.appLabel(it), ctx.appIcon(it)?.toBitmap(96, 96)?.asImageBitmap()) }
                .sortedBy { it.label.lowercase() }
        }
    }
    var excluded by remember { mutableStateOf(Prefs.excludedPackages(ctx)) }
    Group(stringResource(R.string.apps_title), note = stringResource(R.string.apps_desc)) {
        if (apps?.isEmpty() == true) {
            Text(
                stringResource(R.string.apps_empty),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(RowPadding),
            )
        }
        apps?.forEachIndexed { index, app ->
            if (index > 0) GroupDivider()
            SwitchRow(
                checked = app.pkg !in excluded,
                onCheckedChange = { on ->
                    Prefs.setExcluded(ctx, app.pkg, !on)
                    excluded = Prefs.excludedPackages(ctx)
                    LyricBridgeState.hooks?.refreshSessions()
                },
            ) {
                if (app.icon != null) {
                    Image(app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                } else {
                    Spacer(Modifier.size(36.dp))
                }
                HSpace(16)
                RowText(app.label, app.pkg, Modifier.weight(1f))
            }
        }
    }
}

// ---- 通知 ----

@Composable
private fun NotificationSection() {
    val ctx = LocalContext.current
    var player by remember { mutableStateOf(Prefs.notifTapOpensPlayer(ctx)) }
    fun choose(on: Boolean) {
        if (on == player) return
        player = on
        Prefs.setNotifTapOpensPlayer(ctx, on)
        // 代理セッション（メディア通知）のタップ先も差し替えさせる
        LyricBridgeState.hooks?.refreshSessions()
    }
    Group(stringResource(R.string.notif_tap_title)) {
        Column(Modifier.selectableGroup()) {
            RadioRow(!player, stringResource(R.string.notif_tap_app), null) { choose(false) }
            GroupDivider()
            RadioRow(
                player,
                stringResource(R.string.notif_tap_player),
                stringResource(R.string.notif_tap_player_desc),
            ) { choose(true) }
        }
    }
}

@Composable
private fun RadioRow(selected: Boolean, title: String, desc: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        HSpace(16)
        RowText(title, desc, Modifier.weight(1f))
    }
}

// ---- キャッシュ ----

private enum class ClearTarget { Cache, Manual }

@Composable
private fun CacheSection(refresh: Int, onOpenLibrary: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { LyricsStore(ctx) }
    var cache by remember { mutableStateOf<LyricsStore.Stats?>(null) }
    var manual by remember { mutableStateOf<LyricsStore.Stats?>(null) }
    var confirm by remember { mutableStateOf<ClearTarget?>(null) }

    suspend fun reload() = withContext(Dispatchers.IO) {
        cache = store.cacheStats()
        manual = store.manualStats()
    }
    LaunchedEffect(refresh) { reload() }

    Group(stringResource(R.string.cache_title)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenLibrary).padding(RowPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.library_open),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
        GroupDivider()
        DeletableRow(
            stringResource(
                R.string.cache_auto,
                cache?.count ?: 0,
                Formatter.formatShortFileSize(ctx, cache?.bytes ?: 0),
            ),
            // 0 曲でも「見つからなかった」の記録は残っているので、消せるようにしておく
            enabled = cache != null,
        ) { confirm = ClearTarget.Cache }
        GroupDivider()
        DeletableRow(
            stringResource(R.string.cache_manual, manual?.count ?: 0),
            enabled = (manual?.count ?: 0) > 0,
        ) { confirm = ClearTarget.Manual }
    }

    confirm?.let { target ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.cache_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        if (target == ClearTarget.Cache) R.string.cache_confirm_auto else R.string.cache_confirm_manual,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            if (target == ClearTarget.Cache) store.clearAllCache() else store.clearAllManual()
                        }
                        if (target == ClearTarget.Manual) LyricBridgeState.hooks?.reloadLyrics()
                        reload()
                    }
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun DeletableRow(text: String, enabled: Boolean, onDelete: () -> Unit) {
    Row(
        Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = onDelete, enabled = enabled) { Text(stringResource(R.string.action_delete)) }
    }
}

// ---- 詳細 ----

@Composable
private fun AdvancedSection() {
    val ctx = LocalContext.current
    var proxy by remember { mutableStateOf(Prefs.proxyEnabled(ctx)) }
    Group(stringResource(R.string.advanced_title)) {
        SwitchRow(
            checked = proxy,
            onCheckedChange = {
                proxy = it
                Prefs.setProxyEnabled(ctx, it)
                LyricBridgeState.hooks?.refreshSessions()
            },
        ) {
            RowText(stringResource(R.string.proxy_title), stringResource(R.string.proxy_desc), Modifier.weight(1f))
        }
        if (!proxy) {
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                HSpace()
                Text(
                    stringResource(R.string.proxy_off_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        val exit by produceState<LastExit?>(null) {
            value = withContext(Dispatchers.IO) { LastExit.read(ctx) }
        }
        exit?.let {
            GroupDivider()
            val time = DateUtils.formatDateTime(
                ctx, it.atMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
            )
            RowText(
                stringResource(R.string.exit_title),
                time + " · " + stringResource(it.reason) + "\n" + it.detail,
                Modifier.fillMaxWidth().padding(RowPadding),
            )
        }
    }
}
