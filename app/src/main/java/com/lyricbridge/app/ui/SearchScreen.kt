package com.lyricbridge.app.ui

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyricbridge.app.Candidate
import com.lyricbridge.app.Lrc
import com.lyricbridge.app.LyricBridgeState
import com.lyricbridge.app.LyricsRepository
import com.lyricbridge.app.LyricsStore
import com.lyricbridge.app.LyricsProvider
import com.lyricbridge.app.R
import com.lyricbridge.app.ServiceState
import com.lyricbridge.app.ui.theme.card
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface SearchResult {
    data object Idle : SearchResult
    data object Loading : SearchResult
    data class Done(val items: List<Candidate>, val failed: Boolean) : SearchResult
}

/** 歌詞を設定する相手の曲。検索中に次の曲へ進んでも変わらない。 */
private data class TrackRef(val id: String, val title: String, val artist: String, val durationMs: Long) {
    val query: String get() = listOf(artist, title).filter { it.isNotEmpty() }.joinToString(" ")

    /** 検索語がこの曲のままなら、アーティストと曲名を分けて渡す（LyricsPlus は両方が要る）。 */
    fun hintFor(q: String): LyricsProvider.Track? =
        if (q == query.trim()) LyricsProvider.Track(artist, title, durationMs / 1000) else null

    /** 保存済みの一覧に出す曲名。 */
    fun toStored(): LyricsStore.Track = LyricsStore.Track(artist, title, durationMs / 1000)
}

private fun ServiceState.toTrackRef(): TrackRef? =
    if (hasTrack) TrackRef(trackId, title, artist, durationMs) else null

private val TrackRefSaver = listSaver<TrackRef?, Any>(
    save = { t -> if (t == null) emptyList() else listOf(t.id, t.title, t.artist, t.durationMs) },
    restore = { if (it.isEmpty()) null else TrackRef(it[0] as String, it[1] as String, it[2] as String, it[3] as Long) },
)

@Composable
fun SearchScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val state by LyricBridgeState.state.collectAsStateWithLifecycle()
    val repo = remember { LyricsRepository(ctx) }

    var target by rememberSaveable(stateSaver = TrackRefSaver) { mutableStateOf(state.toTrackRef()) }
    var query by rememberSaveable { mutableStateOf(target?.query.orEmpty()) }
    var result by remember { mutableStateOf<SearchResult>(SearchResult.Idle) }
    var expanded by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        focus.clearFocus()
        expanded = null
        result = SearchResult.Loading
        // 前の検索が遅れて終わっても、新しい結果を上書きさせない
        job?.cancel()
        job = scope.launch {
            val hint = target?.hintFor(q)
            val found = withContext(Dispatchers.IO) { repo.search(q, hint) }
            // 同期あり → 長さが近い順に並べる
            val want = (target?.durationMs ?: 0) / 1000
            result = SearchResult.Done(
                found.items.sortedWith(
                    compareByDescending<Candidate> { it.isSynced }
                        .thenBy { if (want > 0 && it.durationSec > 0) kotlin.math.abs(it.durationSec - want) else Long.MAX_VALUE },
                ),
                found.failed,
            )
        }
    }

    // 開いたらすぐ、再生中の曲で検索する
    LaunchedEffect(Unit) { if (query.isNotBlank()) runSearch() }

    // 何も再生していないときに開いた場合は、最初に始まった曲を相手にする
    LaunchedEffect(state.trackId) { if (target == null) target = state.toTrackRef() }

    /** 選んだ歌詞を手動指定として保存し、サービスに取り直させる。 */
    fun apply(trackId: String, action: suspend () -> Unit, toast: Int) {
        scope.launch {
            withContext(Dispatchers.IO) { action() }
            if (LyricBridgeState.current().trackId == trackId) LyricBridgeState.hooks?.reloadLyrics()
            Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    AppScaffold(stringResource(R.string.search_title), onBack) {
        item { TargetTrackHeader(target, state, repo, ::apply) }
        val playing = state.toTrackRef()
        if (target != null && playing != null && playing.id != target?.id) {
            item {
                TrackChangedCard(playing) {
                    target = playing
                    query = playing.query
                    runSearch()
                }
            }
        }
        item {
            TextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                trailingIcon = {
                    IconButton(onClick = { runSearch() }) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.action_search))
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.card,
                    unfocusedContainerColor = MaterialTheme.colorScheme.card,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
        when (val r = result) {
            SearchResult.Idle -> Unit
            SearchResult.Loading -> item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is SearchResult.Done -> {
                if (r.failed) {
                    item { SearchFailed(onRetry = ::runSearch) }
                } else if (r.items.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(r.items.size) { i ->
                    val c = r.items[i]
                    CandidateCard(
                        c = c,
                        wantSec = (target?.durationMs ?: 0) / 1000,
                        expanded = expanded == i,
                        canUse = target != null,
                        onToggle = { expanded = if (expanded == i) null else i },
                        onUse = {
                            target?.let { t ->
                                apply(t.id, { repo.store().writeManual(t.id, c.syncedLyrics, t.toStored()) }, R.string.search_applied)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** 通信できなかったとき。「見つからない」とは分けて伝える。 */
@Composable
private fun SearchFailed(onRetry: () -> Unit) {
    MessageCard(
        Icons.Outlined.CloudOff,
        MaterialTheme.colorScheme.error,
        stringResource(R.string.search_error),
        stringResource(R.string.action_retry),
        onRetry,
    )
}

/** 検索しているあいだに曲が変わったことを知らせる。 */
@Composable
private fun TrackChangedCard(playing: TrackRef, onSwitch: () -> Unit) {
    MessageCard(
        Icons.Outlined.MusicNote,
        MaterialTheme.colorScheme.primary,
        stringResource(R.string.search_track_changed, playing.title),
        stringResource(R.string.action_search_this_track),
        onSwitch,
    )
}

@Composable
private fun MessageCard(icon: ImageVector, color: Color, text: String, action: String, onAction: () -> Unit) {
    Group {
        Row(Modifier.padding(RowPadding), verticalAlignment = Alignment.Top) {
            IconBubble(icon, color)
            HSpace(16)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

/** 歌詞を設定する曲と、手動指定に関する操作。 */
@Composable
private fun TargetTrackHeader(
    target: TrackRef?,
    state: ServiceState,
    repo: LyricsRepository,
    apply: (String, suspend () -> Unit, Int) -> Unit,
) {
    if (target == null) {
        Text(
            stringResource(R.string.search_no_track),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        return
    }
    val id = target.id
    // 手動指定の有無。相手の曲がもう再生中でないこともあるので、保存先を見る
    val manual by produceState<LyricsStore.Entry?>(null, id, state.lyricsStatus, state.source) {
        value = withContext(Dispatchers.IO) { repo.store().readManual(id) }
    }
    Group(stringResource(R.string.search_for)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val meta = listOfNotNull(
                target.artist.takeIf { it.isNotEmpty() },
                (target.durationMs / 1000).takeIf { it > 0 }?.let { formatDuration(it) },
            ).joinToString(" · ")
            Column {
                Text(target.title, style = MaterialTheme.typography.titleMedium)
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (manual != null) {
                    FilledTonalButton(onClick = {
                        apply(id, {
                            repo.store().clearManual(id)
                            repo.store().clearCache(id)
                        }, R.string.search_reverted)
                    }) { Text(stringResource(R.string.action_revert_auto)) }
                }
                if (manual?.disabled != true) {
                    FilledTonalButton(onClick = {
                        apply(id, { repo.store().markNoLyrics(id, target.toStored()) }, R.string.search_marked_none)
                    }) { Text(stringResource(R.string.action_mark_no_lyrics)) }
                }
            }
        }
    }
}

@Composable
private fun CandidateCard(
    c: Candidate,
    wantSec: Long,
    expanded: Boolean,
    canUse: Boolean,
    onToggle: () -> Unit,
    onUse: () -> Unit,
) {
    Group {
        Column(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).animateContentSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(c.trackName.ifEmpty { "?" }, style = MaterialTheme.typography.titleMedium)
            val meta = listOf(c.artistName, c.albumName).filter { it.isNotEmpty() }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge(sourceLabel(c.source), MaterialTheme.colorScheme.onSurfaceVariant)
                if (c.isSynced) {
                    Badge(stringResource(R.string.badge_synced))
                } else {
                    Badge(stringResource(R.string.badge_unsynced), MaterialTheme.colorScheme.error)
                }
                if (c.durationSec > 0) {
                    val diff = if (wantSec > 0) c.durationSec - wantSec else null
                    val close = diff != null && kotlin.math.abs(diff) <= 3
                    Text(
                        formatDuration(c.durationSec) + (diff?.let { " (" + (if (it >= 0) "+" else "−") + kotlin.math.abs(it) + "s)" } ?: ""),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (close) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (expanded) {
                val preview = (c.syncedLyrics?.let { Lrc.plain(it) } ?: c.plainLyrics.orEmpty())
                    .lines().filter { it.isNotBlank() }.take(8).joinToString("\n")
                Text(
                    preview.ifEmpty { stringResource(R.string.search_no_preview) },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                UnisonCredit(c.syncedLyrics)
                if (!c.isSynced) {
                    Text(stringResource(R.string.search_unsynced_note), style = MaterialTheme.typography.bodySmall)
                } else if (!canUse) {
                    Text(stringResource(R.string.search_no_track), style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onUse, enabled = c.isSynced && canUse) {
                    Text(stringResource(R.string.action_use_lyrics))
                }
            }
        }
    }
}
