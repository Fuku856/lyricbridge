package com.lyricbridge.app.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyricbridge.app.Lrc
import com.lyricbridge.app.LyricBridgeState
import com.lyricbridge.app.LyricsStore
import com.lyricbridge.app.R
import com.lyricbridge.app.ui.theme.card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 自動で保存した歌詞と、手動で選んだ歌詞の一覧。1 曲ずつ中身を見たり消したりできる。 */
@Composable
fun LibraryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { LyricsStore(ctx) }
    val state by LyricBridgeState.state.collectAsStateWithLifecycle()
    var manualTab by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<LyricsStore.Item?>(null) }
    // 消したら増やして読み直す
    var version by remember { mutableIntStateOf(0) }
    var cache by remember { mutableStateOf<List<LyricsStore.Item>?>(null) }
    var manual by remember { mutableStateOf<List<LyricsStore.Item>?>(null) }

    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            cache = store.listCache()
            manual = store.listManual()
        }
    }

    fun delete(item: LyricsStore.Item, isManual: Boolean) {
        scope.launch {
            // 消してすぐに一覧を閉じても、探し直しの依頼までは済ませる（閉じると scope が取り消される）
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    if (isManual) {
                        // 検索画面の「自動に戻す」と同じ。残った自動の歌詞に戻らず、探し直す
                        store.clearManual(item.id)
                        store.clearCache(item.id)
                    } else {
                        store.clearCache(item.id)
                    }
                }
                // 再生中の曲の手動指定を外したなら、すぐに探し直させる（自動の歌詞は表示中のものを使い続ける）
                if (isManual && LyricBridgeState.current().trackId == item.id) LyricBridgeState.hooks?.reloadLyrics()
            }
            expanded = null
            version++
        }
    }

    AppScaffold(stringResource(R.string.library_title), onBack) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = !manualTab,
                    onClick = { manualTab = false; expanded = null },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text(stringResource(R.string.library_tab_auto, cache?.size ?: 0)) }
                SegmentedButton(
                    selected = manualTab,
                    onClick = { manualTab = true; expanded = null },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text(stringResource(R.string.library_tab_manual, manual?.size ?: 0)) }
            }
        }
        item {
            TextField(
                value = filter,
                onValueChange = { filter = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                placeholder = { Text(stringResource(R.string.library_filter)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (filter.isNotEmpty()) {
                        IconButton(onClick = { filter = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.library_filter_clear))
                        }
                    }
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.card,
                    unfocusedContainerColor = MaterialTheme.colorScheme.card,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
        val all = if (manualTab) manual else cache
        if (all == null) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            return@AppScaffold
        }
        val q = filter.trim()
        val shown = if (q.isEmpty()) all else all.filter {
            it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true)
        }
        if (shown.isEmpty()) {
            item {
                Text(
                    stringResource(
                        when {
                            all.isNotEmpty() -> R.string.library_no_match
                            manualTab -> R.string.library_empty_manual
                            else -> R.string.library_empty_auto
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        items(shown, key = { (if (manualTab) "m:" else "c:") + it.id }) { item ->
            val isManual = manualTab
            LibraryCard(
                item = item,
                store = store,
                isManual = isManual,
                playing = item.id == state.trackId,
                expanded = expanded == item.id,
                onToggle = { expanded = if (expanded == item.id) null else item.id },
                onDelete = { if (isManual) confirm = item else delete(item, false) },
            )
        }
    }

    confirm?.let { item ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.cache_confirm_title)) },
            text = {
                Text(stringResource(R.string.library_confirm_revert, item.title.ifEmpty { stringResource(R.string.library_unknown) }))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    delete(item, true)
                }) { Text(stringResource(R.string.action_revert_auto)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun LibraryCard(
    item: LyricsStore.Item,
    store: LyricsStore,
    isManual: Boolean,
    playing: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val ctx = LocalContext.current
    Group {
        Column(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).animateContentSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                item.title.ifEmpty { stringResource(R.string.library_unknown) },
                style = MaterialTheme.typography.titleMedium,
            )
            val meta = listOfNotNull(
                item.artist.takeIf { it.isNotEmpty() },
                item.durSec.takeIf { it > 0 }?.let { formatDuration(it) },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (playing) Badge(stringResource(R.string.library_playing))
                if (item.disabled) {
                    Badge(stringResource(R.string.lyrics_disabled), MaterialTheme.colorScheme.error)
                } else if (!isManual) {
                    Badge(sourceLabel(item.source), MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.partial) Badge(stringResource(R.string.library_partial), MaterialTheme.colorScheme.error)
                val when_ = DateUtils.getRelativeTimeSpanString(
                    item.savedAtMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
                ).toString()
                val size = if (item.bytes > 0) " · " + Formatter.formatShortFileSize(ctx, item.bytes) else ""
                Text(
                    stringResource(R.string.library_saved_at, when_) + size,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                val raw by produceState<String?>(null, item.id, isManual) {
                    value = withContext(Dispatchers.IO) {
                        (if (isManual) store.readManual(item.id) else store.readCache(item.id))?.raw
                    }
                }
                if (item.title.isEmpty()) {
                    Text(stringResource(R.string.library_unknown_note), style = MaterialTheme.typography.bodySmall)
                }
                // 読み終わるまでは何も出さない（「本文なし」が一瞬見えないように）
                raw?.takeIf { !item.disabled }?.let { r ->
                    val preview = Lrc.plain(r).lines().filter { it.isNotBlank() }.take(8).joinToString("\n")
                    Text(
                        preview.ifEmpty { stringResource(R.string.search_no_preview) },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                    UnisonCredit(r)
                }
                FilledTonalButton(onClick = onDelete) {
                    Text(stringResource(if (isManual) R.string.action_revert_auto else R.string.action_delete))
                }
            }
        }
    }
}
