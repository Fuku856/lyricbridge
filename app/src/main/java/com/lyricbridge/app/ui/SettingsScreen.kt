package com.lyricbridge.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.lyricbridge.app.LastExit
import com.lyricbridge.app.LocalLrcProvider
import com.lyricbridge.app.LyricBridgeState
import com.lyricbridge.app.LyricsSource
import com.lyricbridge.app.LyricsStore
import com.lyricbridge.app.Prefs
import com.lyricbridge.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SourcesSection() }
            item { TimingSection() }
            item { AppsSection() }
            item { CacheSection() }
            item { AdvancedSection() }
        }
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

    SectionCard(stringResource(R.string.sources_title)) {
        Text(
            stringResource(R.string.sources_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        order.forEachIndexed { index, id ->
            if (index > 0) HorizontalDivider()
            val label = sourceLabel(id)
            SwitchRow(
                checked = enabled[id] == true,
                onCheckedChange = {
                    Prefs.setSourceEnabled(ctx, id, it)
                    enabled = enabled + (id to it)
                    LyricBridgeState.hooks?.reloadLyrics()
                },
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(if (id == LyricsSource.LOCAL) R.string.source_local_desc else R.string.source_lrclib_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { move(id, -1) }, enabled = index > 0) {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.cd_move_up, label))
                }
                IconButton(onClick = { move(id, 1) }, enabled = index < order.size - 1) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.cd_move_down, label))
                }
            }
            if (id == LyricsSource.LOCAL) {
                val folder = tree?.let { folderName(it) }
                Text(
                    when {
                        folder == null -> stringResource(R.string.local_no_folder)
                        scanning -> stringResource(R.string.local_scanning, folder)
                        else -> stringResource(R.string.local_folder, folder, indexCount ?: 0)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker.launch(null) }, enabled = !scanning) {
                        Text(stringResource(if (tree == null) R.string.action_choose_folder else R.string.action_change_folder))
                    }
                    if (tree != null) {
                        OutlinedButton(onClick = { rescan() }, enabled = !scanning) {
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
    SectionCard(stringResource(R.string.timing_global_title)) {
        Text(
            stringResource(R.string.timing_global_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OffsetStepper(value) {
            value = it
            Prefs.setGlobalOffsetMs(ctx, it)
            LyricBridgeState.hooks?.reapplyOffset()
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
    SectionCard(stringResource(R.string.apps_title)) {
        Text(
            stringResource(R.string.apps_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (apps?.isEmpty() == true) {
            Text(stringResource(R.string.apps_empty), style = MaterialTheme.typography.bodyMedium)
        }
        apps?.forEach { app ->
            SwitchRow(
                checked = app.pkg !in excluded,
                onCheckedChange = { on ->
                    Prefs.setExcluded(ctx, app.pkg, !on)
                    excluded = Prefs.excludedPackages(ctx)
                    LyricBridgeState.hooks?.refreshSessions()
                },
            ) {
                if (app.icon != null) {
                    Image(app.icon, contentDescription = null, modifier = Modifier.size(32.dp))
                } else {
                    Spacer(Modifier.size(32.dp))
                }
                HSpace(12)
                Column(Modifier.weight(1f)) {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    Text(app.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// ---- キャッシュ ----

private enum class ClearTarget { Cache, Manual }

@Composable
private fun CacheSection() {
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
    LaunchedEffect(Unit) { reload() }

    SectionCard(stringResource(R.string.cache_title)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    R.string.cache_auto,
                    cache?.count ?: 0,
                    Formatter.formatShortFileSize(ctx, cache?.bytes ?: 0),
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            // 0 曲でも「見つからなかった」の記録は残っているので、消せるようにしておく
            TextButton(onClick = { confirm = ClearTarget.Cache }, enabled = cache != null) {
                Text(stringResource(R.string.action_delete))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.cache_manual, manual?.count ?: 0),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { confirm = ClearTarget.Manual }, enabled = (manual?.count ?: 0) > 0) {
                Text(stringResource(R.string.action_delete))
            }
        }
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

// ---- 詳細 ----

@Composable
private fun AdvancedSection() {
    val ctx = LocalContext.current
    var proxy by remember { mutableStateOf(Prefs.proxyEnabled(ctx)) }
    SectionCard(stringResource(R.string.advanced_title)) {
        SwitchRow(
            checked = proxy,
            onCheckedChange = {
                proxy = it
                Prefs.setProxyEnabled(ctx, it)
                LyricBridgeState.hooks?.refreshSessions()
            },
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.proxy_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.proxy_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!proxy) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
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
            HorizontalDivider()
            Text(stringResource(R.string.exit_title), style = MaterialTheme.typography.bodyLarge)
            Text(
                DateUtils.formatDateTime(
                    ctx, it.atMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
                ) + " · " + stringResource(it.reason),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                it.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
