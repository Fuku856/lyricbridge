package com.lyricbridge.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lyricbridge.app.BuildConfig
import com.lyricbridge.app.R

private const val FORK_REPO = "https://github.com/Fuku856/lyricbridge"
private const val UPSTREAM_REPO = "https://github.com/ShadowBonn21/lyricbridge"
private const val UPSTREAM_TELEGRAM = "https://t.me/shadow1_bonnie"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val LRCLIB_URL = "https://lrclib.net"

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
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
            item {
                SectionCard(stringResource(R.string.app_name)) {
                    Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME))
                    Text(stringResource(R.string.about_tagline), style = MaterialTheme.typography.bodyMedium)
                }
            }
            item {
                SectionCard(stringResource(R.string.about_credits)) {
                    Text(stringResource(R.string.about_original), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { ctx.openUrl(UPSTREAM_TELEGRAM) }) { Text("Telegram") }
                        OutlinedButton(onClick = { ctx.openUrl(UPSTREAM_REPO) }) { Text("GitHub") }
                    }
                    Text(stringResource(R.string.about_fork), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { ctx.openUrl(FORK_REPO) }) { Text("GitHub") }
                }
            }
            item {
                SectionCard(stringResource(R.string.about_data)) {
                    Text(stringResource(R.string.about_lrclib), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { ctx.openUrl(LRCLIB_URL) }) { Text("lrclib.net") }
                }
            }
            item {
                SectionCard(stringResource(R.string.about_license)) {
                    Text(stringResource(R.string.about_license_body), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { ctx.openUrl(LICENSE_URL) }) { Text("GPLv3") }
                }
            }
        }
    }
}
